package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本工作区成员目录（rc.3，登录即可访问）：只回 id/displayName，供分享选人与 @ 提及；路径不在 /api/v1/members/** 下。 */
@RestController
@RequestMapping("/api/v1")
public class MemberDirectoryController {

    public record MemberDirectoryItem(long id, String displayName) {}

    private final AccountApi accountApi;

    public MemberDirectoryController(AccountApi accountApi) {
        this.accountApi = accountApi;
    }

    @GetMapping("/member-directory")
    public List<MemberDirectoryItem> search(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "workspace") String scope) {
        // scope=all 时跨工作区搜索（rc.3 跨工作区协作）；默认仅本工作区
        var users = "all".equalsIgnoreCase(scope)
                ? accountApi.searchAllDirectory(q, 20)
                : accountApi.searchDirectory(user.workspaceId(), q, 20);
        return users.stream()
                .map(view -> new MemberDirectoryItem(view.id(), view.displayName()))
                .toList();
    }
}
