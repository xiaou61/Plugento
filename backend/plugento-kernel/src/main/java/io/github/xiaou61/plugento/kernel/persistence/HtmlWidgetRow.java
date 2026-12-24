package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 交互式 HTML 产物行（html_widgets；同名按版本号递增保留每一版）。 */
public class HtmlWidgetRow {
    public Long id;
    public Long workspaceId;
    public Long sessionId;
    public Long runId;
    public String name;
    public Integer version;
    public String html;
    public Long createdBy;
    public Instant createdAt;
}
