package com.hrrag.service;

import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 本地文件存储服务。
 *
 * <p>按 {@code [子目录/]yyyy/MM/dd/uuid.ext} 分目录存放，避免单目录文件过多导致检索缓慢；
 * 论文中若需扩展为对象存储（OSS/MinIO），只需替换本类实现，业务层无感知。</p>
 *
 * <p><b>三级路径：</b>根目录由 {@link StoragePathService} 决定（yml 默认值，可被后台配置覆盖）；
 * 中段是任务级子目录（爬虫任务的 {@code storage_dir}，已做过穿越校验）；
 * 末段是文件自身的 {@code yyyy/MM/dd/uuid.ext}。数据库里始终只存"相对根目录"的路径，
 * 换盘、换服务器时只改根目录即可，历史记录不用动。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileStorageService {

    private final StoragePathService pathService;

    /** 保存上传文件（无子目录） */
    public String store(MultipartFile file) {
        return store(file, null);
    }

    /** 保存上传文件，可指定任务级子目录 */
    public String store(MultipartFile file, String subDir) {
        String original = StringUtils.hasText(file.getOriginalFilename()) ? file.getOriginalFilename() : "unknown";
        String ext = extension(original);
        String relative = prefix(subDir) + datePath() + UUID.randomUUID().toString().replace("-", "") + ext;
        Path target = resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return relative;
        } catch (IOException e) {
            log.error("文件保存失败", e);
            throw new BizException(ResultCode.FILE_UPLOAD_FAILED);
        }
    }

    /** 保存文本内容（爬虫审核通过后把正文固化为 txt，保证原文可回溯） */
    public String storeText(String text, String prefix) {
        return storeText(text, prefix, null);
    }

    /** 保存文本内容，可指定任务级子目录 */
    public String storeText(String text, String prefix, String subDir) {
        String relative = prefix(subDir) + datePath() + prefix + "-"
                + UUID.randomUUID().toString().replace("-", "") + ".txt";
        Path target = resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, text, StandardCharsets.UTF_8);
            return relative;
        } catch (IOException e) {
            log.error("文本保存失败", e);
            throw new BizException(ResultCode.FILE_UPLOAD_FAILED);
        }
    }

    /** 保存二进制内容（爬虫抓到的 PDF 原件） */
    public String storeBytes(byte[] data, String ext) {
        return storeBytes(data, ext, null);
    }

    /** 保存二进制内容，可指定任务级子目录 */
    public String storeBytes(byte[] data, String ext, String subDir) {
        String relative = prefix(subDir) + datePath() + "crawl-" + UUID.randomUUID().toString().replace("-", "")
                + (ext.startsWith(".") ? ext : "." + ext);
        Path target = resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, data);
            return relative;
        } catch (IOException e) {
            log.error("二进制文件保存失败", e);
            throw new BizException(ResultCode.FILE_UPLOAD_FAILED);
        }
    }

    /** 读取本地文本文件（解析流程使用） */
    public String readText(String relativePath) {
        try {
            return Files.readString(resolve(relativePath), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BizException(ResultCode.DOC_PARSE_FAILED, "文件读取失败：" + e.getMessage());
        }
    }

    /** 相对路径转绝对路径 */
    public Path resolve(String relativePath) {
        return pathService.root().resolve(relativePath).normalize();
    }

    public boolean exists(String relativePath) {
        return StringUtils.hasText(relativePath) && Files.exists(resolve(relativePath));
    }

    public void deleteQuietly(String relativePath) {
        if (!StringUtils.hasText(relativePath)) {
            return;
        }
        try {
            Files.deleteIfExists(resolve(relativePath));
        } catch (IOException e) {
            log.warn("删除文件失败: {}", relativePath);
        }
    }

    /** 文件字节数；文件不存在返回 0，用于爬虫控制台展示"落地文件大小" */
    public long sizeOf(String relativePath) {
        try {
            Path path = resolve(relativePath);
            return Files.exists(path) ? Files.size(path) : 0L;
        } catch (IOException e) {
            return 0L;
        }
    }

    /** 取扩展名（含点号，小写） */
    public static String extension(String filename) {
        int idx = filename.lastIndexOf('.');
        return idx < 0 ? "" : filename.substring(idx).toLowerCase();
    }

    /** 取不含点号的扩展名，如 pdf */
    public static String extName(String filename) {
        String ext = extension(filename);
        return ext.isEmpty() ? "" : ext.substring(1);
    }

    /** 子目录前缀：null / 空串时不加前缀 */
    private static String prefix(String subDir) {
        return StringUtils.hasText(subDir) ? subDir.replace('\\', '/').replaceAll("^/+|/+$", "") + "/" : "";
    }

    private String datePath() {
        return LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd")) + "/";
    }
}
