package com.hrrag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 业务配置聚合类（对应 application.yml 中的 app.*）。
 *
 * <p>设计说明：所有可变参数（模型地址、密钥、检索阈值、爬虫限速）均从配置文件读取，
 * 代码中不出现任何硬编码密钥，满足"配置与代码分离"的工程要求。</p>
 *
 * <p>使用 Java 17 record 做不可变绑定，应用启动后配置即固定，避免运行期被意外修改。</p>
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Jwt jwt,
        Storage storage,
        Cors cors,
        Rag rag,
        Embedding embedding,
        Rerank rerank,
        Qdrant qdrant,
        Crawler crawler,
        Mail mail,
        Verify verify
) {

    /** JWT 配置 */
    public record Jwt(String secret, long expireMinutes, String header, String prefix) {
    }

    /** 本地文件存储配置 */
    public record Storage(String root) {
    }

    /** 跨域配置 */
    public record Cors(List<String> allowedOrigins) {
    }

    /** RAG 检索与生成参数 */
    public record Rag(int chunkSize,
                      int chunkOverlap,
                      int vectorTopK,
                      int keywordTopK,
                      int fusionTopK,
                      int rerankTopN,
                      int rrfK,
                      double minVectorScore,
                      int embeddingBatchSize,
                      int maxContextChars,
                      boolean queryRewrite) {
    }

    /** BGE-M3 向量化服务 */
    public record Embedding(String baseUrl, String apiKey, String model, int dimension) {
    }

    /**
     * CrossEncoder 重排服务。
     *
     * <p>{@code protocol} 用于适配不同厂商的请求/响应格式，当前支持两种：</p>
     * <ul>
     *   <li>{@code XINFERENCE}（默认）：Xinference / TEI 的 {@code POST /v1/rerank}，
     *       body 为 {@code {model, query, documents, top_n}}；</li>
     *   <li>{@code DASHSCOPE}：阿里云百炼 {@code gte-rerank}，
     *       body 为 {@code {model, input:{query, documents}, parameters:{top_n}}}。</li>
     * </ul>
     * 两种协议只是报文结构不同，重排的语义与降级策略完全一致。
     */
    public record Rerank(boolean enabled, String protocol, String baseUrl, String apiKey,
                         String model, int timeoutSeconds) {
    }

    /** Qdrant 向量库 */
    public record Qdrant(String host, int port, String apiKey, String collection, int timeoutSeconds) {
    }

    /** 爬虫参数 */
    public record Crawler(String userAgent,
                          int defaultRateLimitMs,
                          int minRateLimitMs,
                          int maxPagesLimit,
                          int connectTimeoutMs,
                          int readTimeoutMs,
                          boolean respectRobots,
                          int minContentChars,
                          int maxContentChars) {
    }

    /**
     * 邮件发送配置（QQ 邮箱 SMTP/465/SSL）。
     *
     * <p>本项目不接短信通道，注册、改绑邮箱、找回密码的验证码统一走邮件。
     * 真实账号与授权码只放在 git 忽略的 application-local.yml / 环境变量里，
     * 主配置只保留占位符。{@code dryRun=true} 时不真发信，仅把验证码打进日志，便于联调。</p>
     */
    public record Mail(boolean enabled,
                       String host,
                       int port,
                       String username,
                       String password,
                       String fromName,
                       String subject,
                       boolean dryRun,
                       int timeoutMs) {
    }

    /** 动态验证码策略：长度、有效期、限频、尝试次数、重置凭据有效期 */
    public record Verify(int codeLength,
                         int ttlMinutes,
                         int sendIntervalSeconds,
                         int dailyLimit,
                         int maxAttempts,
                         int resetTokenMinutes,
                         String hashPepper) {
    }
}
