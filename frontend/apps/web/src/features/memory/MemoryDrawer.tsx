import { useCallback, useEffect, useState } from 'react';
import type { User } from '@plugento/core';
import {
  Button,
  Drawer,
  Form,
  Input,
  List,
  PlusOutlined,
  Popconfirm,
  Space,
  Switch,
  Tag,
  Typography,
} from '@plugento/ui';
import type { MemoryFormValues, MemoryItem } from '../../shared/types';
import { memoryApi } from './api';

export function MemoryDrawer({
  open,
  token,
  user,
  onClose,
  onError,
}: {
  open: boolean;
  token: string | null;
  user: User;
  onClose: () => void;
  onError: (message: string) => void;
}) {
  const [memoryForm] = Form.useForm<MemoryFormValues>();
  const [memoryItems, setMemoryItems] = useState<MemoryItem[]>([]);
  const [memoryLoading, setMemoryLoading] = useState(false);
  const [memorySaving, setMemorySaving] = useState(false);

  const reloadMemories = useCallback(async () => {
    if (!token) return;
    setMemoryLoading(true);
    try {
      const items = await memoryApi.list(token);
      setMemoryItems(Array.isArray(items) ? items : []);
    } catch (e) {
      setMemoryItems([]);
      onError(e instanceof Error ? e.message : '加载长期记忆失败');
    } finally {
      setMemoryLoading(false);
    }
  }, [token, onError]);

  useEffect(() => {
    if (!open || !token) return;
    void reloadMemories();
  }, [open, token, reloadMemories]);

  async function createMemory(values: MemoryFormValues) {
    if (!token) return;
    setMemorySaving(true);
    onError('');
    try {
      await memoryApi.create(token, user.role, values);
      memoryForm.resetFields();
      await reloadMemories();
    } catch (e) {
      onError(e instanceof Error ? e.message : '保存长期记忆失败');
    } finally {
      setMemorySaving(false);
    }
  }

  async function deleteMemory(id: number) {
    if (!token) return;
    try {
      await memoryApi.remove(token, id);
      await reloadMemories();
    } catch (e) {
      onError(e instanceof Error ? e.message : '删除长期记忆失败');
    }
  }

  return (
    <Drawer open={open} title="长期记忆" width={460} onClose={onClose}>
      <Form<MemoryFormValues> form={memoryForm} layout="vertical" onFinish={(values) => void createMemory(values)}>
        <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]}>
          <Input placeholder="例如：A002 差异口径" />
        </Form.Item>
        <Form.Item name="content" label="内容" rules={[{ required: true, message: '请输入内容' }]}>
          <Input.TextArea rows={3} placeholder="要长期记住的口径或偏好" />
        </Form.Item>
        {user.role === 'ADMIN' && (
          <Form.Item name="shared" label="共享给工作区成员" valuePropName="checked">
            <Switch />
          </Form.Item>
        )}
        <Button type="primary" htmlType="submit" loading={memorySaving} icon={<PlusOutlined />}>
          保存记忆
        </Button>
      </Form>
      <div style={{ marginTop: 'var(--pl-space-16)' }}>
        <List
          loading={memoryLoading}
          dataSource={memoryItems}
          locale={{ emptyText: '暂无长期记忆' }}
          renderItem={(item) => (
            <List.Item
              actions={[
                <Popconfirm key="delete" title="确认删除这条记忆？" onConfirm={() => void deleteMemory(item.id)}>
                  <Button size="small" danger type="link">
                    删除
                  </Button>
                </Popconfirm>,
              ]}
            >
              <List.Item.Meta
                title={
                  <Space size={6}>
                    <Typography.Text strong>{item.title}</Typography.Text>
                    <Tag color={item.shared ? 'blue' : 'default'}>{item.shared ? '共享' : '个人'}</Tag>
                  </Space>
                }
                description={
                  <Typography.Paragraph
                    style={{ margin: 0, whiteSpace: 'pre-wrap' }}
                    ellipsis={{ rows: 3, expandable: true }}
                  >
                    {item.content}
                  </Typography.Paragraph>
                }
              />
            </List.Item>
          )}
        />
      </div>
    </Drawer>
  );
}
