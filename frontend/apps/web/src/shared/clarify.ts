export type ClarifyOption = { label: string; description?: string };

export type ClarifyQuestion = {
  header?: string;
  question: string;
  options?: ClarifyOption[];
  multiSelect?: boolean;
};

/** 解析 ask_user_question 工具参数（ADR-0044）；非法结构返回空数组，由调用方回退为普通工具卡片。 */
export function parseClarifyQuestions(argumentsJson: string): ClarifyQuestion[] {
  try {
    const parsed: unknown = JSON.parse(argumentsJson || '{}');
    const questions = (parsed as { questions?: unknown } | null)?.questions;
    if (!Array.isArray(questions)) return [];
    const out: ClarifyQuestion[] = [];
    for (const item of questions) {
      if (!item || typeof item !== 'object') continue;
      const raw = item as Record<string, unknown>;
      const question = typeof raw.question === 'string' ? raw.question.trim() : '';
      if (!question) continue;
      const options: ClarifyOption[] = [];
      if (Array.isArray(raw.options)) {
        for (const option of raw.options) {
          if (!option || typeof option !== 'object') continue;
          const record = option as Record<string, unknown>;
          const label = typeof record.label === 'string' ? record.label.trim() : '';
          if (!label) continue;
          const description = typeof record.description === 'string' ? record.description.trim() : '';
          options.push(description ? { label, description } : { label });
        }
      }
      out.push({
        question,
        header: typeof raw.header === 'string' && raw.header.trim() ? raw.header.trim() : undefined,
        options: options.length > 0 ? options : undefined,
        multiSelect: raw.multiSelect === true,
      });
    }
    return out;
  } catch {
    return [];
  }
}

/** 把各题的选择/自由输入拼成一条用户消息；未作答的题跳过。 */
export function composeClarifyAnswer(
  questions: ClarifyQuestion[],
  answers: Array<{ selected: string[]; free: string }>,
): string {
  const parts: string[] = [];
  questions.forEach((question, index) => {
    const answer = answers[index];
    if (!answer) return;
    const selected = answer.selected.join('、');
    const free = answer.free.trim();
    const value = [selected, free].filter(Boolean).join('；');
    if (!value) return;
    parts.push(questions.length > 1 ? `${question.question}：${value}` : value);
  });
  return parts.join('\n');
}
