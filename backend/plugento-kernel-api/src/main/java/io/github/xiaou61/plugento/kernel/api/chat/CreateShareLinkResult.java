package io.github.xiaou61.plugento.kernel.api.chat;

/** 创建分享链接的结果：token 明文仅本次返回，path 为前端公开只读路由 `/share/{token}`。 */
public record CreateShareLinkResult(SessionShareLinkView link, String token, String path) {}
