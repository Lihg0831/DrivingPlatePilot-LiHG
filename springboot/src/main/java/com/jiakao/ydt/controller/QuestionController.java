package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import cn.hutool.poi.excel.ExcelReader;
import cn.hutool.poi.excel.ExcelUtil;
import com.jiakao.ydt.examai.service.QuestionTutorCache;
import com.jiakao.ydt.rag.service.QuestionIndexMapStore;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/**
 * 题库维护（管理员）
 */
@RestController
@RequestMapping("/questions")
public class QuestionController {

    private final BizQuestionMapper questionMapper;
    private final QuestionQueryService questionQueryService;
    private final QuestionIndexMapStore questionIndexMapStore;
    private final QuestionTutorCache questionTutorCache;

    @Autowired
    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            ObjectProvider<QuestionIndexMapStore> mapStoreProvider,
            ObjectProvider<QuestionTutorCache> tutorCacheProvider) {
        this(questionMapper, questionQueryService,
                mapStoreProvider != null ? mapStoreProvider.getIfAvailable() : null,
                tutorCacheProvider != null ? tutorCacheProvider.getIfAvailable() : null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService) {
        this(questionMapper, questionQueryService, (QuestionIndexMapStore) null, (QuestionTutorCache) null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore) {
        this(questionMapper, questionQueryService, questionIndexMapStore, (QuestionTutorCache) null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore,
            QuestionTutorCache questionTutorCache) {
        this.questionMapper = questionMapper;
        this.questionQueryService = questionQueryService;
        this.questionIndexMapStore = questionIndexMapStore;
        this.questionTutorCache = questionTutorCache;
    }

    public R<Page<BizQuestion>> page(long current, long size, Integer subject) {
        return page(current, size, subject, null, null);
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<BizQuestion>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Integer subject,
            @RequestParam(required = false) String chapter,
            @RequestParam(required = false) String keyword) {
        validatePage(current, size);
        validateSubject(subject);
        LambdaQueryWrapper<BizQuestion> q = new LambdaQueryWrapper<>();
        if (subject != null) {
            q.eq(BizQuestion::getSubject, subject);
        }
        if (chapter != null && !chapter.isBlank()) {
            q.eq(BizQuestion::getChapter, chapter.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            q.like(BizQuestion::getTitle, keyword.trim());
        }
        q.orderByDesc(BizQuestion::getId);
        return R.ok(questionMapper.selectPage(new Page<>(current, size), q));
    }

    @GetMapping("/chapters")
    @PreAuthorize("hasRole('ADMIN')")
    public R<List<String>> chapters(@RequestParam(required = false) Integer subject) {
        return R.ok(questionQueryService.chapters(subject));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_CREATE",
            resourceType = "QUESTION",
            summarySpel = "'新增题目 subject=' + (#question != null ? #question.subject : '')")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<Void> create(@RequestBody BizQuestion question) {
        validateQuestion(question, "题目");
        question.setId(null);
        if (questionMapper.insert(question) != 1) {
            throw new BusinessException("题目创建失败，请稍后重试");
        }
        return R.ok();
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_UPDATE",
            resourceType = "QUESTION",
            resourceIdSpel = "#id",
            summarySpel = "'更新题目 #' + #id")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<Void> update(@PathVariable Long id, @RequestBody BizQuestion question) {
        if (id == null || questionMapper.selectById(id) == null) {
            throw new BusinessException("题目不存在");
        }
        validateQuestion(question, "题目");
        question.setId(id);
        if (questionMapper.updateById(question) != 1) {
            throw new BusinessException("题目更新失败，请稍后重试");
        }
        if (questionIndexMapStore != null) {
            questionIndexMapStore.markDirty(id);
        }
        if (questionTutorCache != null) {
            questionTutorCache.evictByQuestionId(id);
        }
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_DELETE",
            resourceType = "QUESTION",
            resourceIdSpel = "#id",
            summarySpel = "'删除题目 #' + #id")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<Void> delete(@PathVariable Long id) {
        if (id == null || questionMapper.selectById(id) == null) {
            throw new BusinessException("题目不存在");
        }
        if (questionMapper.deleteById(id) != 1) {
            throw new BusinessException("题目删除失败，请稍后重试");
        }
        if (questionTutorCache != null) {
            questionTutorCache.evictByQuestionId(id);
        }
        return R.ok();
    }

    /**
     * Excel 导入：支持列名为 BizQuestion 字段名或数据库列名
     * 例如：subject / qType / q_type，optionA / option_a 均可。
     */
    @PostMapping("/import")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_IMPORT",
            resourceType = "QUESTION",
            summary = "批量导入题库 Excel")
    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<Void> importExcel(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择要导入的 Excel 文件");
        }
        if (file.getSize() > 10 * 1024 * 1024) {
            throw new BusinessException("Excel 文件不能超过10MB");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (!name.endsWith(".xls") && !name.endsWith(".xlsx")) {
            throw new BusinessException("仅支持 .xls 或 .xlsx 文件");
        }

        try (InputStream in = file.getInputStream()) {
            ExcelReader reader = ExcelUtil.getReader(in);
            List<Map<String, Object>> rows = reader.readAll();
            if (rows == null || rows.isEmpty()) {
                throw new BusinessException("Excel 内容为空");
            }

            List<BizQuestion> questions = new java.util.ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> row = rows.get(i);
                if (row == null || row.isEmpty() || isBlankRow(row)) {
                    continue;
                }
                BizQuestion q = parseQuestionRow(row, i + 2);
                q.setCreateTime(LocalDateTime.now());
                questions.add(q);
            }

            if (questions.isEmpty()) {
                throw new BusinessException("未找到可导入的数据行");
            }

            for (BizQuestion q : questions) {
                if (questionMapper.insert(q) != 1) {
                    throw new BusinessException("题目批量写入失败，已回滚本次导入");
                }
            }
            return R.ok();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("导入失败: " + rootMessage(e));
        }
    }

    private static BizQuestion parseQuestionRow(Map<String, Object> row, int excelRowNum) {
        BizQuestion q = new BizQuestion();
        q.setSubject(parseRequiredInteger(getValue(row, excelRowNum, "subject", "subject_type", "科目"), excelRowNum, "subject"));
        q.setQType(parseRequiredInteger(getValue(row, excelRowNum, "qtype", "q_type", "type", "类型"), excelRowNum, "qType"));
        q.setTitle(requireText(getValue(row, excelRowNum, "title", "question", "题干"), excelRowNum, "title"));
        q.setOptionA(textOrNull(getValue(row, excelRowNum, "optiona", "option_a", "a", "选项a")));
        q.setOptionB(textOrNull(getValue(row, excelRowNum, "optionb", "option_b", "b", "选项b")));
        q.setOptionC(textOrNull(getValue(row, excelRowNum, "optionc", "option_c", "c", "选项c")));
        q.setOptionD(textOrNull(getValue(row, excelRowNum, "optiond", "option_d", "d", "选项d")));
        q.setAnswer(requireText(getValue(row, excelRowNum, "answer", "答案"), excelRowNum, "answer").toUpperCase());
        q.setAnalysis(textOrNull(getValue(row, excelRowNum, "analysis", "explain", "解析")));
        q.setImageUrl(optionalImageUrl(row));
        q.setChapter(textOrNull(getValue(row, excelRowNum, "chapter", "章节")));
        q.setId(null);
        validateQuestion(q, excelRowNum);
        return q;
    }

    private static void validateQuestion(BizQuestion q, int excelRowNum) {
        validateQuestion(q, "第 " + excelRowNum + " 行");
    }

    private static void validateQuestion(BizQuestion q, String prefix) {
        if (q == null) {
            throw new BusinessException(prefix + "：题目不能为空");
        }
        if (q.getSubject() == null || (q.getSubject() != 1 && q.getSubject() != 4)) {
            throw new BusinessException(prefix + "：subject 只能是 1 或 4");
        }
        if (q.getQType() == null || q.getQType() < 1 || q.getQType() > 3) {
            throw new BusinessException(prefix + "：qType 只能是 1、2、3");
        }
        if (q.getTitle() == null || q.getTitle().isBlank()) {
            throw new BusinessException(prefix + "：title 不能为空");
        }
        if (q.getAnswer() == null || q.getAnswer().isBlank()) {
            throw new BusinessException(prefix + "：answer 不能为空");
        }
        if (q.getTitle().length() > 20000) {
            throw new BusinessException(prefix + "：title 不能超过20000个字符");
        }
        assertFieldLength(prefix, "optionA", q.getOptionA(), 512);
        assertFieldLength(prefix, "optionB", q.getOptionB(), 512);
        assertFieldLength(prefix, "optionC", q.getOptionC(), 512);
        assertFieldLength(prefix, "optionD", q.getOptionD(), 512);
        assertFieldLength(prefix, "analysis", q.getAnalysis(), 20000);
        assertFieldLength(prefix, "imageUrl", q.getImageUrl(), 512);
        assertFieldLength(prefix, "chapter", q.getChapter(), 64);
        String answer = q.getAnswer().replaceAll("\\s+", "").toUpperCase();
        q.setAnswer(answer);
        if (!validAnswer(q.getQType(), answer)) {
            throw new BusinessException(prefix + "：answer 与题型不匹配");
        }
    }

    private static boolean validAnswer(Integer qType, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        if (qType == 1) {
            return answer.matches("[A-D]");
        }
        if (qType == 2) {
            return answer.matches("[AB]");
        }
        return answer.matches("[A-D]{2,4}")
                && answer.chars().distinct().count() == answer.length();
    }

    private static boolean exceeds(String value, int max) {
        return value != null && value.length() > max;
    }

    private static void assertFieldLength(String prefix, String field, String value, int max) {
        if (exceeds(value, max)) {
            throw new BusinessException(prefix + "：" + field + " 不能超过" + max + "个字符");
        }
    }

    private static void validateSubject(Integer subject) {
        if (subject != null && subject != 1 && subject != 4) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
    }

    private static void validatePage(long current, long size) {
        if (current < 1 || size < 1 || size > 100) {
            throw new BusinessException("分页参数必须满足 current>=1 且 size 在 1 到 100 之间");
        }
    }

    private static boolean isBlankRow(Map<String, Object> row) {
        return row.values().stream().allMatch(v -> v == null || v.toString().trim().isEmpty());
    }

    private static String getValue(Map<String, Object> row, int excelRowNum, String... aliases) {
        Map<String, Object> normalized = new HashMap<>();
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            normalized.put(normalizeHeader(entry.getKey()), entry.getValue());
        }
        for (String alias : aliases) {
            Object value = normalized.get(normalizeHeader(alias));
            if (value != null) {
                return value.toString().trim();
            }
        }
        throw new BusinessException("第 " + excelRowNum + " 行缺少必要列：" + String.join("/", aliases));
    }

    private static Integer parseRequiredInteger(String text, int excelRowNum, String field) {
        if (text == null || text.isBlank()) {
            throw new BusinessException("第 " + excelRowNum + " 行：" + field + " 不能为空");
        }
        try {
            return new BigDecimal(text.trim()).intValueExact();
        } catch (Exception e) {
            throw new BusinessException("第 " + excelRowNum + " 行：" + field + " 必须是整数");
        }
    }

    private static String requireText(String text, int excelRowNum, String field) {
        if (text == null || text.isBlank()) {
            throw new BusinessException("第 " + excelRowNum + " 行：" + field + " 不能为空");
        }
        return text.trim();
    }

    private static String textOrNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String optionalImageUrl(Map<String, Object> row) {
        Map<String, Object> normalized = new HashMap<>();
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            normalized.put(normalizeHeader(entry.getKey()), entry.getValue());
        }
        for (String alias : new String[]{"imageurl", "image_url", "图片", "image"}) {
            Object value = normalized.get(normalizeHeader(alias));
            if (value != null) {
                String text = value.toString().trim();
                return text.isEmpty() ? null : text;
            }
        }
        return null;
    }

    private static String normalizeHeader(String header) {
        if (header == null) return "";
        return header.trim().toLowerCase().replaceAll("[\\s_\\-]+", "");
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? e.getMessage() : cur.getMessage();
    }
}
