package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Append-only revision repository over {@link SysAgentModelConfigMapper} (SPEC-01 FR-01-04 / §14.2).
 */
@Repository
public class AgentModelConfigRepository {

    public static final String REVISION_CONFLICT_MSG = "配置已被其他管理员修改，请刷新";

    private final SysAgentModelConfigMapper mapper;

    public AgentModelConfigRepository(SysAgentModelConfigMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    public Optional<SysAgentModelConfig> findLatest(AgentModelScope scope) {
        Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(mapper.selectLatestByScope(scope.name()));
    }

    public Optional<SysAgentModelConfig> findRevision(AgentModelScope scope, int revision) {
        Objects.requireNonNull(scope, "scope must not be null");
        if (revision <= 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectByScopeAndRevision(scope.name(), revision));
    }

    public List<SysAgentModelConfig> findRevisions(AgentModelScope scope, int page, int pageSize) {
        Objects.requireNonNull(scope, "scope must not be null");
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(100, pageSize));
        int offset = (safePage - 1) * safeSize;
        return mapper.selectRevisionsByScope(scope.name(), offset, safeSize);
    }

    public long countRevisions(AgentModelScope scope) {
        Objects.requireNonNull(scope, "scope must not be null");
        return mapper.countByScope(scope.name());
    }

    public SysAgentModelConfig insertRevision(SysAgentModelConfig row) {
        Objects.requireNonNull(row, "row must not be null");
        try {
            mapper.insert(row);
            return row;
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ResultCode.CONFLICT.getCode(), REVISION_CONFLICT_MSG);
        }
    }
}
