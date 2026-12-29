package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

/**
 * 本地安全磁盘对象存储实现（默认兜底，包 2 §3.1）：
 * <ul>
 *   <li>白名单正则 + {@code normalize().startsWith(rootDir)} 双重防路径穿越；</li>
 *   <li>同目录临时文件 + 原子移动写入，避免半截文件损坏。</li>
 * </ul>
 */
@Slf4j
public class LocalDiskObjectStorageService implements ObjectStorageService {

    private static final Pattern OBJECT_KEY_PATTERN =
            Pattern.compile("^[a-z0-9][a-z0-9/_-]{1,180}\\.[a-z0-9]{2,8}$");

    private final Path rootDir;

    public LocalDiskObjectStorageService(String localRoot) {
        String configured = (localRoot == null || localRoot.isBlank()) ? "./data/uploads" : localRoot.trim();
        this.rootDir = Path.of(configured).toAbsolutePath().normalize();
    }

    @Override
    public String providerName() {
        return PROVIDER_LOCAL;
    }

    @Override
    public void putObject(String objectKey, byte[] data, String contentType) {
        if (data == null) {
            throw new BusinessException(400, "文件内容不能为空");
        }
        Path target = resolveSafePath(objectKey);
        Path parent = target.getParent();
        Path tmpFile = null;
        try {
            Files.createDirectories(parent);
            tmpFile = Files.createTempFile(parent, ".upload-", ".tmp");
            Files.write(tmpFile, data);
            try {
                Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
            tmpFile = null;
        } catch (IOException ex) {
            log.error("local_storage_put_failed key={}", objectKey, ex);
            throw new BusinessException(500, "文件保存失败，请稍后重试");
        } finally {
            if (tmpFile != null) {
                try {
                    Files.deleteIfExists(tmpFile);
                } catch (IOException ignored) {
                    // best effort cleanup
                }
            }
        }
    }

    @Override
    public StoredObjectData getObject(String objectKey) {
        Path target = resolveSafePath(objectKey);
        if (!Files.isRegularFile(target)) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(target);
            String probed = Files.probeContentType(target);
            String contentType = (probed == null || probed.isBlank()) ? "application/octet-stream" : probed;
            return new StoredObjectData(bytes, contentType, bytes.length);
        } catch (IOException ex) {
            log.error("local_storage_get_failed key={}", objectKey, ex);
            throw new BusinessException(500, "文件读取失败");
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        Path target = resolveSafePath(objectKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            log.warn("local_storage_delete_failed key={} error={}", objectKey, ex.getMessage());
            throw new BusinessException(500, "文件删除失败");
        }
    }

    @Override
    public boolean exists(String objectKey) {
        Path target = resolveSafePath(objectKey);
        return Files.isRegularFile(target);
    }

    public Path getRootDir() {
        return rootDir;
    }

    private Path resolveSafePath(String objectKey) {
        validateObjectKey(objectKey);
        Path target = rootDir.resolve(objectKey).normalize();
        if (!target.startsWith(rootDir) || target.equals(rootDir)) {
            throw new BusinessException(400, "非法的对象存储路径");
        }
        return target;
    }

    public static void validateObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new BusinessException(400, "非法的对象存储路径");
        }
        if (objectKey.startsWith("/") || objectKey.contains("..") || objectKey.contains("\\") || objectKey.contains("//")) {
            throw new BusinessException(400, "非法的对象存储路径");
        }
        for (int i = 0; i < objectKey.length(); i++) {
            char ch = objectKey.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                throw new BusinessException(400, "非法的对象存储路径");
            }
        }
        if (!OBJECT_KEY_PATTERN.matcher(objectKey).matches()) {
            throw new BusinessException(400, "非法的对象存储路径");
        }
    }
}
