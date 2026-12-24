package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.PublicSharedSession;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 免登录公开分享的只读会话接口（rc.3）：凭 token 读取，无效/撤销/过期统一 404。 */
@RestController
@RequestMapping("/api/v1/public/shares")
public class PublicShareController {

    private final ChatApi chatApi;

    public PublicShareController(ChatApi chatApi) {
        this.chatApi = chatApi;
    }

    @GetMapping("/{token}")
    public PublicSharedSession get(@PathVariable String token) {
        return chatApi.getPublicSharedSession(token);
    }
}
