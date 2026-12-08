package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统配置（sys_config，键值对）。
 *
 * <p>只存放"运行期可改、又不该写死在 yml 里"的参数。当前只有一项：
 * {@code storage.root} —— 文件存储根目录，超级管理员可在后台改，
 * 改完立即对新写入生效（已落盘文件的相对路径不变，需要时再显式迁移）。</p>
 */
@Data
@TableName("sys_config")
public class SysConfig {

    @TableId(type = IdType.INPUT)
    private String configKey;

    private String configValue;

    private String description;

    private Long updateBy;

    private LocalDateTime updateTime;
}
