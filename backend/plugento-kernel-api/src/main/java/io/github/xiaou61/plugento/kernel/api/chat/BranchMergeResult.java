package io.github.xiaou61.plugento.kernel.api.chat;

import java.util.List;

/** 采纳分支到主线的结果（ADR-0055）：分支视图、cherry-pick 事件数、产物合并与冲突摘要。 */
public record BranchMergeResult(SessionView branch, int cherryPickedEvents, List<String> mergedArtifacts,
        List<String> renamedArtifacts, List<String> skippedArtifacts, List<String> conflicts) {

    public BranchMergeResult {
        mergedArtifacts = mergedArtifacts == null ? List.of() : List.copyOf(mergedArtifacts);
        renamedArtifacts = renamedArtifacts == null ? List.of() : List.copyOf(renamedArtifacts);
        skippedArtifacts = skippedArtifacts == null ? List.of() : List.copyOf(skippedArtifacts);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
    }
}
