import { useState } from 'react';
import {
  App as AntApp,
  Button,
  Empty,
  Flex,
  Form,
  Input,
  List,
  Modal,
  ProFormDependency,
  ProFormText,
  Typography,
} from '@plugento/ui';
import { errorText } from '../../shared/format';
import { modelsApi } from './api';

/** 模型名输入 + 从 OpenAI 兼容 `/models` 拉取候选列表。 */
export function LlmModelPickerField() {
  const form = Form.useFormInstance();
  const { message } = AntApp.useApp();
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [options, setOptions] = useState<string[]>([]);
  const [keyword, setKeyword] = useState('');

  async function fetchModels(baseUrl?: string, apiKey?: string) {
    if (!baseUrl?.trim()) {
      message.warning('请先填写 Base URL');
      return;
    }
    if (!apiKey?.trim()) {
      message.warning('请先填写 API Key');
      return;
    }
    setLoading(true);
    try {
      const list = await modelsApi.fetchModels(baseUrl.trim(), apiKey.trim());
      setOptions(list);
      setKeyword('');
      setOpen(true);
      if (list.length === 0) message.info('未获取到可用模型');
    } catch (e) {
      message.error(errorText(e, '获取模型列表失败'));
    } finally {
      setLoading(false);
    }
  }

  const filtered = options.filter((model) => model.toLowerCase().includes(keyword.trim().toLowerCase()));

  return (
    <>
      <ProFormDependency name={['baseUrl', 'apiKey']}>
        {({ baseUrl, apiKey }) => (
          <ProFormText
            name="model"
            label="模型"
            placeholder="输入模型名称，或点击右侧按钮从模型列表选择"
            rules={[{ required: true, message: '请输入模型名称' }]}
            fieldProps={{
              addonAfter: (
                <Button
                  type="link"
                  size="small"
                  loading={loading}
                  style={{ paddingInline: 'var(--pl-space-4)', height: 'auto' }}
                  onClick={() => void fetchModels(baseUrl as string | undefined, apiKey as string | undefined)}
                >
                  获取模型
                </Button>
              ),
            }}
          />
        )}
      </ProFormDependency>
      <Modal open={open} title="选择模型" footer={null} width={520} onCancel={() => setOpen(false)} destroyOnHidden>
        <Flex vertical gap="var(--pl-space-12)">
          <Input.Search
            allowClear
            placeholder="搜索模型"
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)}
          />
          <div style={{ maxHeight: 360, overflowY: 'auto' }}>
            {filtered.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配的模型" />
            ) : (
              <List
                size="small"
                dataSource={filtered}
                renderItem={(item) => (
                  <List.Item
                    style={{ cursor: 'pointer', padding: 'var(--pl-space-8)' }}
                    onClick={() => {
                      form.setFieldValue('model', item);
                      setOpen(false);
                      message.success(`已选择模型：${item}`);
                    }}
                  >
                    <Typography.Text code>{item}</Typography.Text>
                  </List.Item>
                )}
              />
            )}
          </div>
        </Flex>
      </Modal>
    </>
  );
}
