import type { Skill } from '@plugento/core';
import { Button, Card, Flex, PaperClipOutlined, Sender, Tag, Tooltip, Typography, Upload } from '@plugento/ui';
import { formatSize } from '../../shared/format';
import type { QueuedMessage, UploadedFile } from '../../shared/types';

export function Composer({
  skills,
  selectedSkillKey,
  onToggleSkill,
  attachments,
  uploading,
  onRemoveAttachment,
  onUploadFile,
  input,
  onInputChange,
  onSend,
  queuedMessages,
  onCancelQueued,
  busy,
  sending,
  currentSessionId,
  currentAgentIsExternal,
}: {
  skills: Skill[];
  selectedSkillKey: string | null;
  onToggleSkill: (skill: Skill) => void;
  attachments: UploadedFile[];
  uploading: boolean;
  onRemoveAttachment: (id: number) => void;
  onUploadFile: (file: File) => void;
  input: string;
  onInputChange: (value: string) => void;
  onSend: (value: string) => void;
  queuedMessages: QueuedMessage[];
  onCancelQueued: (runId: number) => void;
  busy: boolean;
  sending: boolean;
  currentSessionId: number | null;
  currentAgentIsExternal: boolean;
}) {
  return (
    <div className="plugento-composer">
      {queuedMessages.length > 0 && (
        <Flex vertical gap={6}>
          {queuedMessages.map((item) => (
            <Card key={item.eventId} size="small" className="plugento-queued-card">
              <Flex align="center" justify="space-between" gap={8}>
                <Typography.Text ellipsis>
                  <Tag color="gold">排队中</Tag>
                  {item.content}
                </Typography.Text>
                {item.runId != null && (
                  <Button size="small" type="link" danger onClick={() => onCancelQueued(item.runId as number)}>
                    取消
                  </Button>
                )}
              </Flex>
            </Card>
          ))}
        </Flex>
      )}
      {currentAgentIsExternal && (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          外部底座由 Docker 云端沙箱独立执行，不使用工作台技能与工具确认。
        </Typography.Text>
      )}
      {!currentAgentIsExternal && skills.length > 0 && (
        <Flex align="center" wrap gap={6}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            技能：
          </Typography.Text>
          {skills.map((skill) => (
            <Tooltip key={skill.key} title={skill.description}>
              <Tag.CheckableTag checked={selectedSkillKey === skill.key} onChange={() => onToggleSkill(skill)}>
                {skill.name}
              </Tag.CheckableTag>
            </Tooltip>
          ))}
        </Flex>
      )}
      {(attachments.length > 0 || uploading) && (
        <Flex align="center" wrap gap={6}>
          {attachments.map((file) => (
            <Tag key={file.id} icon={<PaperClipOutlined />} closable onClose={() => onRemoveAttachment(file.id)}>
              {file.name}
              {formatSize(file.size) ? `（${formatSize(file.size)}）` : ''}
            </Tag>
          ))}
          {uploading && (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              上传中…
            </Typography.Text>
          )}
        </Flex>
      )}
      <Flex gap={8} align="flex-end">
        <Upload
          showUploadList={false}
          multiple
          accept=".xlsx,.xlsm,.csv,.pdf,.txt,.png,.jpg,.jpeg"
          beforeUpload={(file) => {
            onUploadFile(file);
            return false;
          }}
        >
          <Button icon={<PaperClipOutlined />} loading={uploading}>
            上传
          </Button>
        </Upload>
        <div style={{ flex: 1, minWidth: 0 }}>
          <Sender
            value={input}
            onChange={onInputChange}
            onSubmit={onSend}
            loading={false}
            disabled={!currentSessionId || sending}
            placeholder={
              !currentSessionId
                ? '先在左侧新建会话'
                : busy
                  ? '当前正在运行，输入消息将排队发送…'
                  : '输入消息，Enter 发送…'
            }
            autoSize={{ minRows: 1, maxRows: 4 }}
          />
        </div>
      </Flex>
    </div>
  );
}
