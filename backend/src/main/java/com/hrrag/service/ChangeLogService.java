package com.hrrag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.SysChangeLog;
import com.hrrag.mapper.SysChangeLogMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统迭代日志服务：后台时间线的增删改查。
 *
 * <p>读与写都要求管理端角色（KB_ADMIN / SUPER_ADMIN），在 Controller 上统一声明；
 * 版本号只在新增时唯一性提醒（允许同版本多条记录，比如同一版本分多次上线）。</p>
 */
@Service
@RequiredArgsConstructor
public class ChangeLogService {

    private final SysChangeLogMapper mapper;

    /** 全量日志，按创建时间倒序（最新迭代在最前） */
    public List<Views.ChangeLogView> list() {
        return mapper.selectList(new LambdaQueryWrapper<SysChangeLog>()
                        .orderByDesc(SysChangeLog::getId)).stream()
                .map(this::toView)
                .toList();
    }

    public Long create(Requests.ChangeLogReq req) {
        SysChangeLog log = new SysChangeLog();
        log.setVersion(req.version().trim());
        log.setTitle(req.title().trim());
        log.setContent(req.content().trim());
        log.setCreatedBy(SecurityUtils.currentUsername());
        log.setCreateTime(LocalDateTime.now());
        log.setUpdateTime(LocalDateTime.now());
        mapper.insert(log);
        return log.getId();
    }

    public void update(Long id, Requests.ChangeLogReq req) {
        SysChangeLog log = mustGet(id);
        log.setVersion(req.version().trim());
        log.setTitle(req.title().trim());
        log.setContent(req.content().trim());
        log.setUpdateTime(LocalDateTime.now());
        mapper.updateById(log);
    }

    public void delete(Long id) {
        mustGet(id);
        mapper.deleteById(id);
    }

    private SysChangeLog mustGet(Long id) {
        SysChangeLog log = mapper.selectById(id);
        if (log == null) {
            throw new BizException(ResultCode.NOT_FOUND, "迭代记录不存在或已删除");
        }
        return log;
    }

    private Views.ChangeLogView toView(SysChangeLog log) {
        return new Views.ChangeLogView(log.getId(), log.getVersion(), log.getTitle(), log.getContent(),
                log.getCreatedBy(), log.getCreateTime(), log.getUpdateTime());
    }
}
