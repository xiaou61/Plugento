package io.github.xiaou61.plugento.kernel.slot;

import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.persistence.CapabilityBindingMapper;
import io.github.xiaou61.plugento.kernel.persistence.CapabilityBindingRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 启动时把 capability_bindings 中已启用的工作区槽位绑定恢复到内存，重启后不丢失工作区级绑定。 */
@Component
public class SlotBindingLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SlotBindingLoader.class);

    private final CapabilityBindingMapper bindingMapper;
    private final SlotRegistry slotRegistry;

    public SlotBindingLoader(CapabilityBindingMapper bindingMapper, SlotRegistry slotRegistry) {
        this.bindingMapper = bindingMapper;
        this.slotRegistry = slotRegistry;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (CapabilityBindingRow row : bindingMapper.listAllEnabled()) {
            try {
                SlotType type = SlotType.valueOf(row.slot);
                if (row.workspaceId != null && slotRegistry.available(type).contains(row.extensionId)) {
                    slotRegistry.bindWorkspace(type, row.workspaceId, row.extensionId);
                }
            } catch (RuntimeException e) {
                log.warn("恢复槽位绑定失败（workspace={}, slot={}, extension={}）：{}",
                        row.workspaceId, row.slot, row.extensionId, e.getMessage());
            }
        }
    }
}
