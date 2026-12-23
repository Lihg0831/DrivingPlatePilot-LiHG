package com.jiakao.ydt.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizRagQuestionIndexMap;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizRagQuestionIndexMapMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class MybatisQuestionIndexMapStore implements QuestionIndexMapStore {

    private static final int DELETE_BATCH_SIZE = 200;
    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);

    private final BizRagQuestionIndexMapMapper mapMapper;
    private final BizQuestionMapper questionMapper;

    public MybatisQuestionIndexMapStore(
            BizRagQuestionIndexMapMapper mapMapper,
            BizQuestionMapper questionMapper) {
        this.mapMapper = Objects.requireNonNull(mapMapper, "mapMapper");
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
    }

    @Override
    public Map<Long, Entry> findBySubject(Integer subject) {
        LambdaQueryWrapper<BizRagQuestionIndexMap> query = new LambdaQueryWrapper<>();
        if (subject != null) {
            query.eq(BizRagQuestionIndexMap::getSubject, subject);
        }
        List<BizRagQuestionIndexMap> rows = mapMapper.selectList(query);
        Map<Long, Entry> result = new LinkedHashMap<>();
        if (rows == null) {
            return result;
        }
        for (BizRagQuestionIndexMap row : rows) {
            if (row != null && row.getQuestionId() != null) {
                result.put(row.getQuestionId(), new Entry(
                        row.getQuestionId(),
                        row.getSubject(),
                        row.getVectorId(),
                        row.getContentHash(),
                        Boolean.TRUE.equals(row.getDirty())));
            }
        }
        return result;
    }

    @Override
    public void upsertAll(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (Entry entry : entries) {
            if (entry == null || entry.questionId() == null) {
                continue;
            }
            BizRagQuestionIndexMap entity = new BizRagQuestionIndexMap();
            entity.setQuestionId(entry.questionId());
            entity.setSubject(entry.subject());
            entity.setVectorId(entry.vectorId());
            entity.setContentHash(entry.contentHash());
            entity.setDirty(false);
            entity.setIndexedAt(now);
            if (mapMapper.updateById(entity) == 0) {
                mapMapper.insert(entity);
            }
        }
    }

    @Override
    public void deleteByQuestionIds(Collection<Long> questionIds) {
        if (questionIds == null || questionIds.isEmpty()) {
            return;
        }
        List<Long> ids = questionIds.stream().filter(Objects::nonNull).distinct().toList();
        for (int start = 0; start < ids.size(); start += DELETE_BATCH_SIZE) {
            int end = Math.min(start + DELETE_BATCH_SIZE, ids.size());
            mapMapper.deleteBatchIds(new ArrayList<>(ids.subList(start, end)));
        }
    }

    @Override
    public void markDirty(Long questionId) {
        if (questionId == null) {
            return;
        }
        mapMapper.update(null, new LambdaUpdateWrapper<BizRagQuestionIndexMap>()
                .eq(BizRagQuestionIndexMap::getQuestionId, questionId)
                .set(BizRagQuestionIndexMap::getDirty, true));
    }

    @Override
    public Summary summarize() {
        List<BizQuestion> liveQuestions = questionMapper.selectList(
                new LambdaQueryWrapper<BizQuestion>()
                        .select(BizQuestion::getId, BizQuestion::getSubject)
                        .in(BizQuestion::getSubject, SUPPORTED_SUBJECTS));
        List<BizRagQuestionIndexMap> mappedRows = mapMapper.selectList(
                new LambdaQueryWrapper<BizRagQuestionIndexMap>()
                        .select(BizRagQuestionIndexMap::getQuestionId,
                                BizRagQuestionIndexMap::getSubject,
                                BizRagQuestionIndexMap::getDirty));

        Map<Long, BizRagQuestionIndexMap> mappedById = new LinkedHashMap<>();
        if (mappedRows != null) {
            for (BizRagQuestionIndexMap row : mappedRows) {
                if (row != null && row.getQuestionId() != null) {
                    mappedById.put(row.getQuestionId(), row);
                }
            }
        }

        int s1Source = 0;
        int s4Source = 0;
        int s1Indexed = 0;
        int s4Indexed = 0;
        int pendingAdd = 0;
        int pendingUpdate = 0;
        Map<Long, Integer> liveById = new LinkedHashMap<>();

        if (liveQuestions != null) {
            for (BizQuestion q : liveQuestions) {
                if (q == null || q.getId() == null) {
                    continue;
                }
                liveById.put(q.getId(), q.getSubject());
                if (Integer.valueOf(1).equals(q.getSubject())) {
                    s1Source++;
                } else if (Integer.valueOf(4).equals(q.getSubject())) {
                    s4Source++;
                }
                BizRagQuestionIndexMap mapped = mappedById.get(q.getId());
                if (mapped == null) {
                    pendingAdd++;
                } else {
                    if (Integer.valueOf(1).equals(q.getSubject())) {
                        s1Indexed++;
                    } else if (Integer.valueOf(4).equals(q.getSubject())) {
                        s4Indexed++;
                    }
                    if (Boolean.TRUE.equals(mapped.getDirty())
                            || !Objects.equals(mapped.getSubject(), q.getSubject())) {
                        pendingUpdate++;
                    }
                }
            }
        }

        int pendingDelete = 0;
        for (Long mappedId : mappedById.keySet()) {
            if (!liveById.containsKey(mappedId)) {
                pendingDelete++;
            }
        }

        return new Summary(s1Source, s4Source, s1Indexed, s4Indexed, pendingAdd, pendingUpdate, pendingDelete);
    }
}
