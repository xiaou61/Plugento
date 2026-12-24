import { useEffect, useState } from 'react';
import type { ChatMention, MemberDirectoryItem, Skill } from '@plugento/core';
import {
  Button,
  Card,
  Flex,
  Input,
  PaperClipOutlined,
  Segmented,
  Sender,
  Tag,
  Tooltip,
  Typography,
  Upload,
} from '@plugento/ui';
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
  canCancelQueued,
  sendTarget,
  onSendTargetChange,
  searchMembers,
  onMention,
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
  /** 是否可取消该排队项：本人发起或 Editor+（ADR-0034） */
  canCancelQueued?: (runId: number) => boolean;
  /** 发送目标：对 Agent（发起 Run）或对成员（Chat mode，仅 @Agent 唤起 Agent） */
  sendTarget: 'agent' | 'member';
  onSendTargetChange: (target: 'agent' | 'member') => void;
  /** @ 提及面板的成员搜索（来自 /api/v1/member-directory） */
  searchMembers?: (query: string) => Promise<MemberDirectoryItem[]>;
  onMention?: (mention: ChatMention) => void;
}) {
  const [mentionOpen, setMentionOpen] = useState(false);
  const [mentionQuery, setMentionQuery] = useState('');
  const [memberCandidates, setMemberCandidates] = useState<MemberDirectoryItem[]>([]);

  useEffect(() => {
    if (!mentionOpen || !searchMembers) {
      setMemberCandidates([]);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      searchMembers(mentionQuery.trim())
        .then((items) => {
          if (!cancelled) setMemberCandidates(Array.isArray(items) ? items : []);
        })
        .catch(() => {
          if (!cancelled) setMemberCandidates([]);
        });
    }, 300);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mentionOpen, mentionQuery]);

  function insertMention(label: string, mention: ChatMention) {
    const prefix = input.trim().length === 0 || /\s$/.test(input) ? input : `${input} `;
    onInputChange(`${prefix}@${label} `);
    onMention?.(mention);
    setMentionOpen(false);
    setMentionQuery('');
  }

  return (
    <div className="plugento-composer">
      {queuedMessages.length > 0 && (
        <Flex vertical gap={6}>
          {queuedMessages.map((item) => (
            <Card key={item.eventId} size="small" className="plugento-queued-card">
              <Flex align="center" justify="space-between" gap={8}>
                <Typography.Text ellipsis>
                  <Tag color="gold">排队中</Tag>
                  {item.senderName ? `${item.senderName}：` : ''}
                  {item.content}
                </Typography.Text>
                {item.runId != null && (canCancelQueued ? canCancelQueued(item.runId) : true) && (
                  <Button size="small" type="link" danger onClick={() => onCancelQueued(item.runId as number)}>
                    取消
                  </Button>
                )}
              </Flex>
            </Card>
          ))}
        </Flex>
      )}
      <Flex align="center" justify="space-between" wrap gap={8}>
        <Segmented
          size="small"
          value={sendTarget}
          onChange={(value) => onSendTargetChange(value === 'member' ? 'member' : 'agent')}
          options={[
            { label: '对 Agent', value: 'agent' },
            { label: '对成员', value: 'member' },
          ]}
        />
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          {sendTarget === 'member' ? '对成员：消息不触发运行，@Agent 才唤起 Agent' : '对 Agent：运行中发送会自动排队'}
        </Typography.Text>
      </Flex>
      {mentionOpen && (
        <Card size="small" className="plugento-mention-panel">
          <Flex vertical gap={6}>
            <Input
              size="small"
              allowClear
              value={mentionQuery}
              onChange={(event) => setMentionQuery(event.target.value)}
              placeholder="搜索同工作区成员…"
            />
            <Flex wrap gap={6}>
              <Button size="small" onClick={() => insertMention('Agent', { type: 'agent', label: 'Agent' })}>
                @Agent
              </Button>
              {memberCandidates.map((member) => (
                <Button
                  key={member.id}
                  size="small"
                  onClick={() =>
                    insertMention(member.displayName, { type: 'user', id: member.id, label: member.displayName })
                  }
                >
                  @{member.displayName}
                </Button>
              ))}
            </Flex>
          </Flex>
        </Card>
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
        <Button onClick={() => setMentionOpen((open) => !open)}>@</Button>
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
                : sendTarget === 'member'
                  ? '对成员说话；@Agent 可唤起 Agent…'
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
