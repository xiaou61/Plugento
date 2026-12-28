import { useState } from 'react';
import { api } from '@plugento/core';
import { AgentIcon, App as AntApp, Button, Flex, Space, Typography, Upload, UploadOutlined } from '@plugento/ui';
import { errorText } from '../../shared/format';

export function AgentIconUpload({ value, onChange }: { value?: string; onChange?: (value: string) => void }) {
  const { message } = AntApp.useApp();
  const [uploading, setUploading] = useState(false);

  async function upload(file: File) {
    if (!file.type.startsWith('image/')) {
      message.error('请选择 PNG / JPG / WebP / GIF 图片');
      return;
    }
    if (file.size > 1024 * 1024) {
      message.error('图标不能超过 1MB');
      return;
    }
    setUploading(true);
    try {
      const form = new FormData();
      form.append('file', file);
      const result = await api.upload<{ url: string }>('/api/v1/agent-profiles/icon', form);
      onChange?.(result.url);
      message.success('图标已上传');
    } catch (e) {
      message.error(errorText(e, '图标上传失败'));
    } finally {
      setUploading(false);
    }
  }

  return (
    <Flex align="center" gap="var(--pl-space-12)">
      <AgentIcon icon={value} size={48} />
      <Flex vertical gap="var(--pl-space-8)">
        <Space>
          <Upload
            accept="image/png,image/jpeg,image/webp,image/gif"
            showUploadList={false}
            beforeUpload={(file) => {
              void upload(file as File);
              return false;
            }}
          >
            <Button icon={<UploadOutlined />} loading={uploading}>
              上传图标
            </Button>
          </Upload>
          {value && value !== '🤖' && <Button onClick={() => onChange?.('🤖')}>恢复默认</Button>}
        </Space>
        <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
          支持 PNG / JPG / WebP / GIF，建议正方形，不超过 1MB
        </Typography.Text>
      </Flex>
    </Flex>
  );
}
