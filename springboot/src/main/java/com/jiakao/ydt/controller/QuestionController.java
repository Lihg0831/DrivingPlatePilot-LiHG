package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import com.jiakao.ydt.examai.service.QuestionTutorCache;
import com.jiakao.ydt.rag.service.QuestionIndexMapStore;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.QuestionBatchImportRequest;
import com.jiakao.ydt.studyplus.dto.QuestionBatchImportVO;
import com.jiakao.ydt.studyplus.dto.SeedBuiltinResultVO;
import com.jiakao.ydt.studyplus.service.MultiLicenseQuestionSeedService;
import com.jiakao.ydt.studyplus.service.StudyPlusService;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;

/**
 * 题库维护（管理员）
 */
@RestController
@RequestMapping("/questions")
public class QuestionController {

    private static final int MAX_BATCH_IMPORT_ITEMS = 500;

    private final BizQuestionMapper questionMapper;
    private final QuestionQueryService questionQueryService;
    private final QuestionIndexMapStore questionIndexMapStore;
    private final QuestionTutorCache questionTutorCache;
    private final MultiLicenseQuestionSeedService multiLicenseQuestionSeedService;
    private final StudyPlusService studyPlusService;

    @Autowired
    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            ObjectProvider<QuestionIndexMapStore> mapStoreProvider,
            ObjectProvider<QuestionTutorCache> tutorCacheProvider,
            ObjectProvider<MultiLicenseQuestionSeedService> seedServiceProvider,
            ObjectProvider<StudyPlusService> studyPlusServiceProvider) {
        this(questionMapper, questionQueryService,
                mapStoreProvider != null ? mapStoreProvider.getIfAvailable() : null,
                tutorCacheProvider != null ? tutorCacheProvider.getIfAvailable() : null,
                seedServiceProvider != null ? seedServiceProvider.getIfAvailable() : null,
                studyPlusServiceProvider != null ? studyPlusServiceProvider.getIfAvailable() : null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService) {
        this(questionMapper, questionQueryService, (QuestionIndexMapStore) null, (QuestionTutorCache) null, null, null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore) {
        this(questionMapper, questionQueryService, questionIndexMapStore, (QuestionTutorCache) null, null, null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore,
            QuestionTutorCache questionTutorCache) {
        this(questionMapper, questionQueryService, questionIndexMapStore, questionTutorCache, null, null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore,
            QuestionTutorCache questionTutorCache,
            MultiLicenseQuestionSeedService multiLicenseQuestionSeedService) {
        this(questionMapper, questionQueryService, questionIndexMapStore, questionTutorCache,
                multiLicenseQuestionSeedService, null);
    }

    public QuestionController(
            BizQuestionMapper questionMapper,
            QuestionQueryService questionQueryService,
            QuestionIndexMapStore questionIndexMapStore,
            QuestionTutorCache questionTutorCache,
            MultiLicenseQuestionSeedService multiLicenseQuestionSeedService,
            StudyPlusService studyPlusService) {
        this.questionMapper = questionMapper;
        this.questionQueryService = questionQueryService;
        this.questionIndexMapStore = questionIndexMapStore;
        this.questionTutorCache = questionTutorCache;
        this.multiLicenseQuestionSeedService = multiLicenseQuestionSeedService;
        this.studyPlusService = studyPlusService;
    }

    public R<Page<BizQuestion>> page(long current, long size, Integer subject) {
        return page(current, size, subject, null, null, null, null, null);
    }

    public R<Page<BizQuestion>> page(
            long current,
            long size,
            Integer subject,
            String chapter,
            String keyword) {
        return page(current, size, subject, chapter, keyword, null, null, null);
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<BizQuestion>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Integer subject,
            @RequestParam(required = false) String chapter,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String licenseType,
            @RequestParam(required = false) String regionCode,
            @RequestParam(required = false) String specialTopic) {
        validatePage(current, size);
        validateSubject(subject);
        String normLicense = QuestionQueryService.normalizeLicenseTypeFilter(licenseType);
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(regionCode);
        String normTopic = QuestionQueryService.normalizeSpecialTopicFilter(specialTopic);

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
        if (!"ALL".equals(normLicense)) {
            if ("C1".equals(normLicense) || "C2".equals(normLicense)) {
                q.and(w -> w.isNull(BizQuestion::getLicenseTypes)
                        .or().eq(BizQuestion::getLicenseTypes, "")
                        .or().apply("FIND_IN_SET({0}, license_types) > 0", normLicense));
            } else {
                q.apply("FIND_IN_SET({0}, license_types) > 0", normLicense);
            }
        }
        if (!"ALL".equals(normRegion)) {
            q.and(w -> w.isNull(BizQuestion::getRegionCode)
                    .or().eq(BizQuestion::getRegionCode, "")
                    .or().eq(BizQuestion::getRegionCode, "ALL")
                    .or().eq(BizQuestion::getRegionCode, normRegion));
        }
        if (!"ALL".equals(normTopic)) {
            if (QuestionQueryService.TOPIC_TRAFFIC_SIGN.equals(normTopic)) {
                q.and(w -> w.eq(BizQuestion::getSpecialTopic, QuestionQueryService.TOPIC_TRAFFIC_SIGN)
                        .or().like(BizQuestion::getChapter, "标志")
                        .or().like(BizQuestion::getTitle, "标志")
                        .or().like(BizQuestion::getTitle, "标线"));
            } else if (QuestionQueryService.TOPIC_POLICE_GESTURE.equals(normTopic)) {
                q.and(w -> w.eq(BizQuestion::getSpecialTopic, QuestionQueryService.TOPIC_POLICE_GESTURE)
                        .or().like(BizQuestion::getChapter, "手势")
                        .or().like(BizQuestion::getTitle, "手势"));
            }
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
        if (studyPlusService != null) {
            studyPlusService.evictMnemonicCache(id);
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
        if (studyPlusService != null) {
            studyPlusService.evictMnemonicCache(id);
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
            List<BizQuestion> questions = parseExcelQuestions(in);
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

    List<BizQuestion> parseExcelQuestions(InputStream in) throws Exception {
        try (Workbook workbook = WorkbookFactory.create(in)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new BusinessException("Excel 内容为空");
            }
            Sheet sheet = workbook.getSheetAt(0);
            int firstRowNum = sheet.getFirstRowNum();
            int lastRowNum = sheet.getLastRowNum();
            Row headerRow = sheet.getRow(firstRowNum);
            if (headerRow == null || lastRowNum <= firstRowNum) {
                throw new BusinessException("Excel 内容为空");
            }

            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            short lastCol = headerRow.getLastCellNum();
            if (lastCol <= 0) {
                throw new BusinessException("Excel 表头为空");
            }
            List<String> headers = new ArrayList<>(lastCol);
            boolean hasAnyHeader = false;
            for (int c = 0; c < lastCol; c++) {
                String header = formatCell(headerRow.getCell(c), formatter, evaluator);
                if (!header.isEmpty()) {
                    hasAnyHeader = true;
                }
                headers.add(header);
            }
            if (!hasAnyHeader) {
                throw new BusinessException("Excel 表头为空");
            }

            List<BizQuestion> questions = new ArrayList<>();
            boolean hasDataRows = false;
            for (int r = firstRowNum + 1; r <= lastRowNum; r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                Map<String, Object> rowMap = new HashMap<>();
                for (int c = 0; c < headers.size(); c++) {
                    String header = headers.get(c);
                    if (header.isEmpty()) {
                        continue;
                    }
                    String val = formatCell(row.getCell(c), formatter, evaluator);
                    if (!val.isEmpty()) {
                        rowMap.put(header, val);
                    }
                }
                if (rowMap.isEmpty() || isBlankRow(rowMap)) {
                    continue;
                }
                hasDataRows = true;
                BizQuestion q = parseQuestionRow(rowMap, r + 1);
                q.setCreateTime(LocalDateTime.now());
                questions.add(q);
            }
            if (!hasDataRows) {
                throw new BusinessException("Excel 内容为空");
            }
            return questions;
        }
    }

    private static String formatCell(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) {
            return "";
        }
        String text = formatter.formatCellValue(cell, evaluator);
        return text == null ? "" : text.trim();
    }

    @PostMapping("/batch-import")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_BATCH_IMPORT",
            resourceType = "QUESTION",
            summary = "批量导入多车型/地区题库")
    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<QuestionBatchImportVO> batchImport(@RequestBody QuestionBatchImportRequest req) {
        if (req == null) {
            throw new BusinessException("导入请求不能为空");
        }
        String format = req.getFormat() == null ? "JSON" : req.getFormat().trim().toUpperCase(Locale.ROOT);
        List<BizQuestion> candidates;
        if ("JSON".equals(format)) {
            if (req.getItems() == null || req.getItems().isEmpty()) {
                throw new BusinessException("导入题目列表不能为空");
            }
            if (req.getItems().size() > MAX_BATCH_IMPORT_ITEMS) {
                throw new BusinessException("单次最多批量导入 " + MAX_BATCH_IMPORT_ITEMS + " 道题目");
            }
            candidates = new ArrayList<>(req.getItems().size());
            for (int i = 0; i < req.getItems().size(); i++) {
                BizQuestion item = req.getItems().get(i);
                validateQuestion(item, "第 " + (i + 1) + " 条");
                item.setId(null);
                item.setCreateTime(LocalDateTime.now());
                candidates.add(item);
            }
        } else if ("CSV".equals(format)) {
            candidates = parseCsvQuestions(req.getCsvContent());
        } else {
            throw new BusinessException("仅支持 JSON 或 CSV 格式导入");
        }

        List<BizQuestion> existing = questionMapper.selectList(
                new QueryWrapper<BizQuestion>().select("id", "subject", "title"));
        Set<String> existingKeys = new HashSet<>();
        if (existing != null) {
            for (BizQuestion q : existing) {
                if (q != null && q.getSubject() != null && q.getTitle() != null) {
                    existingKeys.add(q.getSubject() + "::" + q.getTitle().trim());
                }
            }
        }

        int imported = 0;
        int skipped = 0;
        for (BizQuestion q : candidates) {
            String key = q.getSubject() + "::" + q.getTitle().trim();
            if (!existingKeys.add(key)) {
                skipped++;
                continue;
            }
            if (questionMapper.insert(q) != 1) {
                throw new BusinessException("题目批量写入失败，已回滚本次导入");
            }
            imported++;
        }
        return R.ok(new QuestionBatchImportVO(imported, skipped));
    }

    @PostMapping("/seed-builtin")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "QUESTION",
            action = "QUESTION_SEED_BUILTIN",
            resourceType = "QUESTION",
            summary = "幂等写入内置多车型与专项种子题")
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, allEntries = true)
    })
    public R<SeedBuiltinResultVO> seedBuiltin() {
        if (multiLicenseQuestionSeedService == null) {
            throw new BusinessException("内置种子服务暂不可用");
        }
        return R.ok(multiLicenseQuestionSeedService.seedBuiltinQuestions());
    }

    private List<BizQuestion> parseCsvQuestions(String csvContent) {
        if (csvContent == null || csvContent.isBlank()) {
            throw new BusinessException("CSV 内容不能为空");
        }
        String clean = csvContent.startsWith("\uFEFF") ? csvContent.substring(1) : csvContent;
        List<List<String>> rows = parseCsvRows(clean);
        if (rows.size() < 2) {
            throw new BusinessException("CSV 必须包含表头和至少一条数据行");
        }
        List<String> headers = rows.get(0);
        if (headers == null || headers.isEmpty()) {
            throw new BusinessException("CSV 表头不能为空");
        }
        List<BizQuestion> list = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> cols = rows.get(i);
            if (cols == null || cols.stream().allMatch(c -> c == null || c.trim().isEmpty())) {
                continue;
            }
            if (list.size() >= MAX_BATCH_IMPORT_ITEMS) {
                throw new BusinessException("单次最多批量导入 " + MAX_BATCH_IMPORT_ITEMS + " 道题目");
            }
            Map<String, Object> rowMap = new HashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                String header = headers.get(c);
                if (header != null && !header.isBlank()) {
                    String val = c < cols.size() ? cols.get(c) : "";
                    rowMap.put(header, val);
                }
            }
            BizQuestion q = parseQuestionRow(rowMap, i + 1);
            q.setCreateTime(LocalDateTime.now());
            list.add(q);
        }
        if (list.isEmpty()) {
            throw new BusinessException("未找到可导入的数据行");
        }
        return list;
    }

    private static List<List<String>> parseCsvRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char ch = text.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(ch);
                }
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    currentRow.add(field.toString());
                    field.setLength(0);
                } else if (ch == '\r') {
                    if (i + 1 < len && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    currentRow.add(field.toString());
                    field.setLength(0);
                    rows.add(currentRow);
                    currentRow = new ArrayList<>();
                } else if (ch == '\n') {
                    currentRow.add(field.toString());
                    field.setLength(0);
                    rows.add(currentRow);
                    currentRow = new ArrayList<>();
                } else {
                    field.append(ch);
                }
            }
        }
        if (inQuotes) {
            throw new BusinessException("CSV 格式错误：存在未闭合的引号");
        }
        if (field.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(field.toString());
            rows.add(currentRow);
        }
        return rows;
    }

    private static BizQuestion parseQuestionRow(Map<String, Object> row, int excelRowNum) {
        BizQuestion q = new BizQuestion();
        q.setSubject(parseRequiredInteger(getValue(row, excelRowNum, "subject", "subject_type", "科目"), excelRowNum, "subject"));
        q.setQType(parseRequiredInteger(getValue(row, excelRowNum, "qtype", "q_type", "type", "类型"), excelRowNum, "qType"));
        q.setTitle(requireText(getValue(row, excelRowNum, "title", "question", "题干"), excelRowNum, "title"));
        q.setOptionA(optionalValue(row, "optiona", "option_a", "a", "选项a"));
        q.setOptionB(optionalValue(row, "optionb", "option_b", "b", "选项b"));
        q.setOptionC(optionalValue(row, "optionc", "option_c", "c", "选项c"));
        q.setOptionD(optionalValue(row, "optiond", "option_d", "d", "选项d"));
        q.setAnswer(requireText(getValue(row, excelRowNum, "answer", "答案"), excelRowNum, "answer").toUpperCase());
        q.setAnalysis(optionalValue(row, "analysis", "explain", "解析"));
        q.setImageUrl(optionalImageUrl(row));
        q.setChapter(optionalValue(row, "chapter", "章节"));
        q.setLicenseTypes(optionalValue(row, "licensetypes", "license_types", "车型", "准驾车型"));
        q.setRegionCode(optionalValue(row, "regioncode", "region_code", "地区", "地区编码"));
        q.setSpecialTopic(optionalValue(row, "specialtopic", "special_topic", "专项", "专项标识"));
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
        try {
            q.setLicenseTypes(QuestionQueryService.normalizeLicenseTypesCsv(q.getLicenseTypes()));
            q.setRegionCode(QuestionQueryService.normalizeRegionCodeValue(q.getRegionCode()));
            q.setSpecialTopic(QuestionQueryService.normalizeSpecialTopicValue(q.getSpecialTopic()));
        } catch (BusinessException ex) {
            throw new BusinessException(ex.getCode(), prefix + "：" + ex.getMessage());
        }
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
        return optionalValue(row, "imageurl", "image_url", "图片", "image");
    }

    private static String optionalValue(Map<String, Object> row, String... aliases) {
        Map<String, Object> normalized = new HashMap<>();
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            normalized.put(normalizeHeader(entry.getKey()), entry.getValue());
        }
        for (String alias : aliases) {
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
