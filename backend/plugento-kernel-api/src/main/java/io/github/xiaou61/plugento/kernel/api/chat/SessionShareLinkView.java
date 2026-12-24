package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;

/** 会话公开分享链接视图（rc.3 免登录分享，仅回 token 前缀，明文只在创建时返回一次）。 */
public record SessionShareLinkView(long id, String tokenPrefix, Instant expiresAt, Instant createdAt) {}
