package com.projlife.file.access;

/**
 * 附件访问校验 SPI（R32 专家评审 B-7 落地：file:download 为全员功能权限，
 * 横向面——持权者枚举 id 下载他人业务对象附件——由业务模块按 bizType 注册校验实现）。
 *
 * 装配语义：
 * - 接口定义在 module-file，实现放各业务模块（依赖方向：业务模块 → module-file，无环）；
 * - FileService 收集全部实现 bean（Spring List 注入），bizType 命中 supports 的实现说了算；
 * - 无实现命中（如 file-service 独立部署无业务模块）→ 放行（内网信任现状，与 A-27 一致）；
 * - 任一命中实现拒绝即拒绝（403）。
 */
public interface AttachmentAccessValidator {

    /** 本实现是否管辖该 bizType 的附件（如 "CONTRACT"） */
    boolean supports(String bizType);

    /** 当前登录用户是否可读该业务对象下的附件（内部走数据范围守卫） */
    boolean canRead(String bizType, String bizId);
}
