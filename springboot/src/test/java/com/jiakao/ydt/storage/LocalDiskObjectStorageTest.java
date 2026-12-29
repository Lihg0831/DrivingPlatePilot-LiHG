package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalDiskObjectStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void putGetExistsOverwriteAndDeleteRoundTrip() {
        LocalDiskObjectStorageService storage = new LocalDiskObjectStorageService(tempDir.toString());
        assertThat(storage.providerName()).isEqualTo(ObjectStorageService.PROVIDER_LOCAL);

        String key = "avatar/2026/12/29/a1b2c3d4.png";
        byte[] first = "png-bytes-v1".getBytes(StandardCharsets.UTF_8);
        byte[] second = "png-bytes-v2-updated".getBytes(StandardCharsets.UTF_8);

        assertThat(storage.exists(key)).isFalse();
        assertThat(storage.getObject(key)).isNull();

        storage.putObject(key, first, "image/png");
        assertThat(storage.exists(key)).isTrue();
        StoredObjectData read1 = storage.getObject(key);
        assertThat(read1).isNotNull();
        assertThat(read1.content()).isEqualTo(first);
        assertThat(read1.contentLength()).isEqualTo(first.length);

        // Atomic overwrite
        storage.putObject(key, second, "image/png");
        StoredObjectData read2 = storage.getObject(key);
        assertThat(read2).isNotNull();
        assertThat(read2.content()).isEqualTo(second);

        // Delete and idempotent second delete
        storage.deleteObject(key);
        assertThat(storage.exists(key)).isFalse();
        assertThat(storage.getObject(key)).isNull();
        storage.deleteObject(key);
    }

    @Test
    void rejectsPathTraversalBackslashesAbsolutePathsAndInvalidKeys() {
        LocalDiskObjectStorageService storage = new LocalDiskObjectStorageService(tempDir.toString());
        byte[] payload = new byte[]{1, 2, 3};

        String[] badKeys = {
                null,
                "",
                "   ",
                "../etc/passwd",
                "avatar/../../secret.png",
                "/abs/path/file.png",
                "avatar\\evil.png",
                "avatar//double.png",
                "avatar/bad\0null.png",
                "avatar/noext",
                "AVATAR/UpperCase.png",
                "a/".repeat(100) + "long.png"
        };

        for (String badKey : badKeys) {
            assertThatThrownBy(() -> storage.putObject(badKey, payload, "image/png"))
                    .as("putObject must reject key: %s", badKey)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

            assertThatThrownBy(() -> storage.getObject(badKey))
                    .as("getObject must reject key: %s", badKey)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

            assertThatThrownBy(() -> storage.deleteObject(badKey))
                    .as("deleteObject must reject key: %s", badKey)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

            assertThatThrownBy(() -> storage.exists(badKey))
                    .as("exists must reject key: %s", badKey)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
        }
    }
}
