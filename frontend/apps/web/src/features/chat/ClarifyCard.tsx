import { memo, useMemo, useState, type ReactNode } from 'react';
import { Button, Card, Flex, Input, Space, Tag, Typography } from '@plugento/ui';
import { composeClarifyAnswer, parseClarifyQuestions, type ClarifyQuestion } from '../../shared/clarify';

/** 澄清问题卡片（ADR-0044 v2-B）：按需懒加载，避免占用工作台首屏体积。 */
const ClarifyCard = memo(function ClarifyCard({
  cardKey,
  argumentsJson,
  interactive,
  onAnswer,
  fallback,
}: {
  cardKey: string;
  argumentsJson: string;
  interactive: boolean;
  onAnswer: (text: string) => void;
  fallback?: ReactNode;
}) {
  const questions = useMemo(() => parseClarifyQuestions(argumentsJson), [argumentsJson]);
  const [selected, setSelected] = useState<Record<number, string[]>>({});
  const [free, setFree] = useState<Record<number, string>>({});
  const answers = questions.map((_, index) => ({ selected: selected[index] ?? [], free: free[index] ?? '' }));
  const composed = composeClarifyAnswer(questions, answers);
  if (questions.length === 0) return fallback ?? null;

  function pick(questionIndex: number, question: ClarifyQuestion, label: string, directSend: boolean) {
    if (!interactive) return;
    if (directSend) {
      onAnswer(label);
      return;
    }
    setSelected((prev) => {
      const current = prev[questionIndex] ?? [];
      if (question.multiSelect) {
        return {
          ...prev,
          [questionIndex]: current.includes(label) ? current.filter((value) => value !== label) : [...current, label],
        };
      }
      return { ...prev, [questionIndex]: [label] };
    });
  }

  function submit() {
    if (interactive && composed) onAnswer(composed);
  }

  return (
    <Card
      size="small"
      className="plugento-clarify-card"
      title={
        <Space size={6}>
          <Tag color="blue">澄清提问</Tag>
          <Typography.Text strong style={{ fontSize: 'var(--pl-font-md)' }}>
            Agent 想先确认一下
          </Typography.Text>
        </Space>
      }
    >
      <Flex vertical gap="var(--pl-space-8)">
        {questions.map((question, questionIndex) => {
          const chosen = selected[questionIndex] ?? [];
          const directSend = interactive && questions.length === 1 && !question.multiSelect;
          const descriptions = (question.options ?? [])
            .filter((option) => option.description)
            .map((option) => `${option.label}：${option.description}`);
          return (
            <Flex vertical gap="var(--pl-space-8)" key={`${cardKey}-${questionIndex}`}>
              {question.header && <Tag className="plugento-clarify-header">{question.header}</Tag>}
              <Typography.Text strong>{question.question}</Typography.Text>
              {question.options && (
                <Flex wrap gap="var(--pl-space-8)">
                  {question.options.map((option) => (
                    <Button
                      key={option.label}
                      size="small"
                      type={chosen.includes(option.label) ? 'primary' : 'default'}
                      aria-pressed={chosen.includes(option.label)}
                      disabled={!interactive}
                      title={option.description}
                      onClick={() => pick(questionIndex, question, option.label, Boolean(directSend))}
                    >
                      {option.label}
                    </Button>
                  ))}
                </Flex>
              )}
              {descriptions.length > 0 && (
                <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
                  {descriptions.join('；')}
                </Typography.Text>
              )}
              {interactive && (
                <Input
                  size="small"
                  aria-label={`自由输入回答：${question.question}`}
                  placeholder="也可以直接输入你的回答"
                  value={free[questionIndex] ?? ''}
                  onChange={(event) => setFree((prev) => ({ ...prev, [questionIndex]: event.target.value }))}
                  onPressEnter={submit}
                />
              )}
            </Flex>
          );
        })}
        {interactive ? (
          <Flex justify="flex-end">
            <Button type="primary" size="small" disabled={!composed} onClick={submit}>
              发送回答
            </Button>
          </Flex>
        ) : (
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-sm)' }}>
            已回答，或等待有发言权限的成员在下方输入框回答。
          </Typography.Text>
        )}
      </Flex>
    </Card>
  );
});

export default ClarifyCard;
