package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import java.util.List;
import org.springframework.stereotype.Service;

/** 交互式沙箱 HTML 产物读取（Viewer+ 可按会话读取；渲染在独立沙箱 iframe 中进行）。 */
@Service
public class WidgetService implements WidgetApi {

    private final HtmlWidgetMapper widgetMapper;
    private final SessionAccess sessionAccess;

    public WidgetService(HtmlWidgetMapper widgetMapper, SessionAccess sessionAccess) {
        this.widgetMapper = widgetMapper;
        this.sessionAccess = sessionAccess;
    }

    @Override
    public List<HtmlWidgetView> listBySession(long workspaceId, long userId, long sessionId) {
        SessionRow session = sessionAccess.require(workspaceId, userId, sessionId, SessionRole.VIEWER).session();
        return widgetMapper.listBySession(session.id).stream().map(this::toView).toList();
    }

    @Override
    public HtmlWidgetContent getContent(long workspaceId, long userId, long widgetId) {
        HtmlWidgetRow row = widgetMapper.findById(widgetId)
                .orElseThrow(() -> new NotFoundException("HTML 产物不存在"));
        sessionAccess.require(workspaceId, userId, row.sessionId, SessionRole.VIEWER);
        return new HtmlWidgetContent(row.id, row.sessionId, row.runId, row.name,
                row.version == null ? 1 : row.version, row.html);
    }

    private HtmlWidgetView toView(HtmlWidgetRow row) {
        return new HtmlWidgetView(row.id, row.sessionId, row.runId, row.name,
                row.version == null ? 1 : row.version, row.createdAt);
    }
}
