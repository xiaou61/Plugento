import { useEffect, useState } from 'react';
import { Alert, App as AntApp, Card, CheckOutlined, Col, Empty, Flex, Row, Tag, Typography } from '@plugento/ui';
import { errorText } from '../../shared/format';
import { useAdminRefreshToken } from '../../shared/hooks';
import { SectionHead } from '../../shared/ui';
import { slotsApi } from './api';
import { SLOT_GROUPS } from './constants';
import type { SlotView } from './types';
import './slots.css';

export default function SlotsPage() {
  const { message } = AntApp.useApp();
  const refreshToken = useAdminRefreshToken();
  const [slots, setSlots] = useState<SlotView[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const reload = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    let active = true;
    slotsApi
      .list()
      .then((list) => {
        if (active) setSlots(list);
      })
      .catch((e) => {
        if (active) message.error(errorText(e, '加载槽位失败'));
      });
    return () => {
      active = false;
    };
  }, [reloadKey, refreshToken, message]);

  async function bindSlot(slot: SlotView, extensionId: string) {
    try {
      await slotsApi.bind(slot.slot, extensionId);
      message.success(`已将「${slot.label || slot.slot}」切换到 ${extensionId}`);
      reload();
    } catch (e) {
      message.error(errorText(e, '绑定失败'));
    }
  }

  return (
    <Flex vertical gap="var(--pl-space-24)">
      <Alert
        type="info"
        showIcon
        message="槽位决定平台使用哪套能力实现：只有登记了多个实现的槽位可在此切换，切换仅对当前工作区生效并持久化保存（未单独绑定的工作区沿用平台默认实现）；Agent 的运行底座、技能与提示词在「Agent 市场」按 Agent 配置。"
      />
      {SLOT_GROUPS.map((group) => (
        <section key={group.title}>
          <SectionHead title={group.title} hint={`${group.slots.length} 个槽位 · ${group.hint}`} />
          <Row gutter={[16, 16]} align="stretch">
            {slots
              .filter((slot) => group.slots.includes(slot.slot))
              .map((slot) => {
                const current = slot.options.find((option) => option.extensionId === slot.currentExtensionId);
                const switchable = slot.options.length > 1;
                return (
                  <Col key={slot.slot} xs={24} lg={12} xl={8}>
                    <Card size="small" className="plugento-slot-card">
                      <Flex vertical gap="var(--pl-space-8)">
                        <div>
                          <Flex align="center" gap="var(--pl-space-8)" wrap>
                            <Typography.Text strong>{slot.label || slot.slot}</Typography.Text>
                            <Tag>{slot.slot}</Tag>
                            <Tag color={switchable ? 'blue' : 'default'}>{switchable ? '可切换' : '仅内置实现'}</Tag>
                          </Flex>
                          <Typography.Paragraph
                            type="secondary"
                            style={{ fontSize: 'var(--pl-font-sm)', margin: 'var(--pl-space-4) 0 0' }}
                          >
                            {slot.description}
                          </Typography.Paragraph>
                        </div>
                        <div className="plugento-slot-current">
                          <span className="plugento-slot-label">当前实现</span>
                          <Flex align="center" gap="var(--pl-space-8)" wrap>
                            <Tag color="blue">{current?.name ?? slot.currentExtensionId ?? '未绑定'}</Tag>
                            {slot.currentExtensionId && (
                              <Typography.Text code style={{ fontSize: 'var(--pl-font-sm)' }}>
                                {slot.currentExtensionId}
                              </Typography.Text>
                            )}
                          </Flex>
                        </div>
                        {switchable && (
                          <div className="plugento-slot-switch">
                            <span className="plugento-slot-label">切换为</span>
                            <Flex wrap gap="var(--pl-space-8)">
                              {slot.options.map((option) => {
                                const active = option.extensionId === slot.currentExtensionId;
                                return (
                                  <button
                                    key={option.extensionId}
                                    type="button"
                                    disabled={active}
                                    className={`plugento-slot-option${active ? ' is-active' : ''}`}
                                    onClick={() => {
                                      if (!active) void bindSlot(slot, option.extensionId);
                                    }}
                                  >
                                    {active && <CheckOutlined />}
                                    <span>{option.name}</span>
                                  </button>
                                );
                              })}
                            </Flex>
                          </div>
                        )}
                      </Flex>
                    </Card>
                  </Col>
                );
              })}
          </Row>
        </section>
      ))}
      {slots.length === 0 && <Empty description="暂无槽位信息" />}
    </Flex>
  );
}
