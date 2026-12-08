package com.hrrag.common;

/**
 * 全局错误码。
 *
 * <p>约定：2xx 成功、4xx 客户端问题、5xx 服务端问题，1xxx 为业务自定义错误。
 * 前端只需判断 code == 200 即成功。</p>
 */
public enum ResultCode {

    SUCCESS(200, "操作成功"),
    BAD_REQUEST(400, "请求参数不合法"),
    UNAUTHORIZED(401, "登录已过期，请重新登录"),
    FORBIDDEN(403, "没有访问权限"),
    NOT_FOUND(404, "资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方式不支持"),
    ERROR(500, "服务器内部错误"),

    /* ---------------- 业务错误 ---------------- */
    USER_NOT_FOUND(1001, "用户不存在"),
    PASSWORD_ERROR(1002, "账号或密码错误"),
    USER_DISABLED(1003, "账号已被禁用"),
    USERNAME_EXISTS(1004, "账号已存在"),
    CANNOT_DELETE_SELF(1005, "不能删除当前登录账号"),

    DOC_NOT_FOUND(1101, "文档不存在"),
    DOC_STATUS_ILLEGAL(1102, "当前文档状态不允许该操作"),
    DOC_PARSE_FAILED(1103, "文档解析失败"),
    CHUNK_NOT_FOUND(1104, "切片不存在"),
    FILE_UPLOAD_FAILED(1105, "文件保存失败"),
    FILE_TYPE_UNSUPPORTED(1106, "不支持的文件类型"),

    CRAWL_TASK_RUNNING(1201, "任务正在运行中"),
    CRAWL_TASK_NOT_FOUND(1202, "采集任务不存在"),
    RESOURCE_NOT_FOUND(1203, "采集资源不存在"),
    RESOURCE_ALREADY_REVIEWED(1204, "该资源已审核，不能重复操作"),

    RAG_NO_CONTEXT(1301, "知识库中暂未检索到相关规范条文"),
    MODEL_SERVICE_ERROR(1302, "大模型服务调用失败，请稍后重试");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
