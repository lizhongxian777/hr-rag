package com.hrrag;

import com.hrrag.common.BizException;
import com.hrrag.config.AppProperties;
import com.hrrag.mapper.SysConfigMapper;
import com.hrrag.service.StoragePathService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 存储路径校验单元测试。
 *
 * <p>这是本模块唯一的安全边界：任务级子目录由管理员在后台填写，
 * 一旦允许 {@code ../} 穿越，采集到的文件就可能被写到存储根目录之外。
 * 因此这里对"越界、绝对路径、盘符路径"逐个断言，作为论文"安全性设计"一节的实证。</p>
 */
class StoragePathServiceTest {

    @TempDir
    Path tempRoot;

    private StoragePathService service;

    @BeforeEach
    void setUp() {
        SysConfigMapper configMapper = mock(SysConfigMapper.class);
        // 未配置 storage.root 时回落到 yml 的值（这里用临时目录模拟）
        when(configMapper.selectById(StoragePathService.KEY_STORAGE_ROOT)).thenReturn(null);
        AppProperties properties = mock(AppProperties.class);
        when(properties.storage()).thenReturn(new AppProperties.Storage(tempRoot.toString()));
        service = new StoragePathService(configMapper, properties);
    }

    @Test
    @DisplayName("正常子目录：去首尾斜杠、统一为正斜杠")
    void shouldNormalizeSubDir() {
        assertEquals("crawl/gb-standards", service.normalizeSubDir("crawl/gb-standards"));
        assertEquals("crawl/sub", service.normalizeSubDir("crawl//sub/"));
        assertEquals("crawl/2026", service.normalizeSubDir(" crawl\\2026 "));
    }

    @Test
    @DisplayName("空值表示按默认规则存放，返回 null")
    void shouldReturnNullForBlank() {
        assertNull(service.normalizeSubDir(null));
        assertNull(service.normalizeSubDir("   "));
    }

    @Test
    @DisplayName("路径穿越（../）必须被拒绝")
    void shouldRejectTraversal() {
        assertThrows(BizException.class, () -> service.normalizeSubDir("../outside"));
        assertThrows(BizException.class, () -> service.normalizeSubDir("crawl/../../outside"));
    }

    @Test
    @DisplayName("绝对路径与盘符路径必须被拒绝")
    void shouldRejectAbsolutePath() {
        assertThrows(BizException.class, () -> service.normalizeSubDir("/etc/passwd"));
        assertThrows(BizException.class, () -> service.normalizeSubDir("D:/hr-rag"));
    }
}
