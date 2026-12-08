package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import com.hrrag.entity.SysConfig;
import com.hrrag.mapper.SysConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 存储路径解析服务（三级路径的"根"）。
 *
 * <p><b>为什么要单独一层：</b>存储根目录需要在运行期可改（答辩现场换盘符、换服务器都可能），
 * 写死在 yml 里就得重启。这里把它放到 {@code sys_config}，读取时做 30 秒缓存，
 * 改配置后立刻 {@link #refresh()} 失效缓存，既避免每次读写文件都查库，又能即时生效。</p>
 *
 * <p><b>安全边界：</b>所有"任务级子目录"只接受相对路径，且必须落在根目录之内
 * （{@code normalize().startsWith(root)}）。这样即便管理端误填 {@code ../../windows}
 * 也无法把文件写到根目录之外，是本模块唯一的路径穿越防线。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StoragePathService {

    /** 系统配置中存储根目录的键名 */
    public static final String KEY_STORAGE_ROOT = "storage.root";
    /** 根目录缓存有效期：30 秒（配置更新会主动失效，这里只是兜底） */
    private static final long CACHE_TTL_MS = 30_000L;

    private final SysConfigMapper configMapper;
    private final AppProperties properties;

    private volatile Path cachedRoot;
    private volatile long cachedAt;

    /** 当前生效的存储根目录（绝对路径，目录不存在时自动创建） */
    public Path root() {
        Path cached = cachedRoot;
        if (cached != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
            return cached;
        }
        Path resolved = resolveRoot();
        cachedRoot = resolved;
        cachedAt = System.currentTimeMillis();
        return resolved;
    }

    /** 当前生效根目录的字符串形式（给前端展示用） */
    public String rootPath() {
        return root().toString();
    }

    /** yml 中配置的默认根目录（作为"未配置时的回落值"展示） */
    public String defaultRootPath() {
        return absolute(properties.storage().root()).toString();
    }

    /** 修改存储根目录（仅超管）；只影响后续写入，已落盘文件的相对路径不变 */
    public String changeRoot(String newRoot, Long operatorId) {
        if (!StringUtils.hasText(newRoot)) {
            throw new BizException(ResultCode.BAD_REQUEST, "存储目录不能为空");
        }
        // 注意：必须先判 isAbsolute 再 toAbsolutePath，否则相对路径会被悄悄补成
        // "当前工作目录 + 相对路径"（isAbsolute 恒为 true），校验形同虚设
        Path input;
        try {
            input = Paths.get(newRoot.trim());
        } catch (InvalidPathException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "路径格式不合法：" + newRoot);
        }
        if (!input.isAbsolute()) {
            throw new BizException(ResultCode.BAD_REQUEST, "请填写绝对路径，例如 D:/hr-rag/files");
        }
        Path path = input.toAbsolutePath().normalize();
        try {
            Files.createDirectories(path);
            // 真实写一次再删掉：只有"能创建且能写"才允许保存，避免配完才发现没权限
            Path probe = Files.createTempFile(path, ".write-test", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException | SecurityException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "目录不可写：" + e.getMessage());
        }
        SysConfig config = configMapper.selectById(KEY_STORAGE_ROOT);
        if (config == null) {
            config = new SysConfig();
            config.setConfigKey(KEY_STORAGE_ROOT);
            config.setConfigValue(path.toString());
            config.setDescription("文件存储根目录（绝对路径；为空则使用 application.yml 的 app.storage.root）");
            config.setUpdateBy(operatorId);
            configMapper.insert(config);
        } else {
            config.setConfigValue(path.toString());
            config.setUpdateBy(operatorId);
            configMapper.updateById(config);
        }
        refresh();
        log.info("存储根目录已切换为 {}（操作人 {}）", path, operatorId);
        return path.toString();
    }

    /**
     * 恢复为 application.yml 中的默认根目录（清空 sys_config 的覆盖值）。
     *
     * <p>改错目录之后必须有一条"回到默认"的路，否则只能手工改库。</p>
     */
    public String resetRoot(Long operatorId) {
        // config_value 置空要用 UpdateWrapper：MyBatis-Plus 的 updateById 会忽略 null 字段
        configMapper.update(null, Wrappers.<SysConfig>lambdaUpdate()
                .eq(SysConfig::getConfigKey, KEY_STORAGE_ROOT)
                .set(SysConfig::getConfigValue, null)
                .set(SysConfig::getUpdateBy, operatorId));
        refresh();
        String fallback = defaultRootPath();
        log.info("存储根目录已恢复默认 {}（操作人 {}）", fallback, operatorId);
        return fallback;
    }

    /**
     * 校验并规范化任务级子目录。
     *
     * @param subDir 管理端填写的相对子目录，可为空
     * @return 规范化后的相对路径（正斜杠、无首尾斜杠）；入参为空时返回 null
     */
    public String normalizeSubDir(String subDir) {
        if (!StringUtils.hasText(subDir)) {
            return null;
        }
        String raw = subDir.trim().replace('\\', '/');
        if (raw.startsWith("/") || raw.matches("^[A-Za-z]:.*")) {
            throw new BizException(ResultCode.BAD_REQUEST, "任务子目录请填写相对路径，例如 crawl/gb-standards");
        }
        Path root = root();
        Path target;
        try {
            target = root.resolve(raw).normalize();
        } catch (InvalidPathException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "子目录包含非法字符");
        }
        // 关键防线：规范化后必须仍在根目录内，拦截 ../ 穿越
        if (!target.startsWith(root)) {
            throw new BizException(ResultCode.BAD_REQUEST, "子目录不能超出存储根目录");
        }
        String relative = root.relativize(target).toString().replace('\\', '/');
        return relative.isEmpty() ? null : relative;
    }

    /** 配置变更后主动失效缓存 */
    public void refresh() {
        cachedRoot = null;
        cachedAt = 0L;
    }

    /** 读配置；读取失败（如库未就绪）时静默回落 yml，避免启动期文件操作全部失败 */
    private Path resolveRoot() {
        String configured = null;
        try {
            SysConfig config = configMapper.selectById(KEY_STORAGE_ROOT);
            configured = config == null ? null : config.getConfigValue();
        } catch (Exception e) {
            log.warn("读取 storage.root 配置失败，回落到 yml 配置：{}", e.getMessage());
        }
        Path path = StringUtils.hasText(configured)
                ? absolute(configured)
                : absolute(properties.storage().root());
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new BizException(ResultCode.FILE_UPLOAD_FAILED, "无法创建存储目录：" + path);
        }
        return path;
    }

    private static Path absolute(String path) {
        try {
            return Paths.get(path).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "路径格式不合法：" + path);
        }
    }
}
