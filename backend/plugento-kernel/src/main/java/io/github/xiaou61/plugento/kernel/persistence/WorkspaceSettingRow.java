package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class WorkspaceSettingRow {

    public Long id;
    public Long workspaceId;
    public String settingKey;
    public String valueJson;
    public Instant updatedAt;
}
