export type WorkMode = 'office' | 'code';

export const WORK_MODE_KEY = 'plugento.workbench.workMode';

export const BUILTIN_TOOL_TITLES: Record<string, string> = {
  excel__list_sheets: '查看工作表',
  excel__read_table: '读取表格',
  excel__diff_tables: '比对两张表',
  excel__write_result: '生成差异表',
  'excel-gateway__list_sheets': '查看工作表',
  'excel-gateway__read_table': '读取表格',
  'excel-gateway__diff_tables': '比对两张表',
  'excel-gateway__write_result': '生成差异表',
  'report-tools__format_summary': '整理对账摘要',
  'mock-erp__make_artifact': '生成文件',
  ask_user_question: '澄清提问',
};

export function readWorkMode(): WorkMode {
  try {
    return window.localStorage.getItem(WORK_MODE_KEY) === 'code' ? 'code' : 'office';
  } catch {
    return 'office';
  }
}

export function toolDisplayTitle(toolName: string): string {
  return BUILTIN_TOOL_TITLES[toolName] ?? toolName;
}

function toolShortName(toolName: string): string {
  const index = toolName.lastIndexOf('__');
  return index >= 0 ? toolName.slice(index + 2) : toolName;
}

function fileLabel(value: unknown): string {
  const text = typeof value === 'string' ? value : '';
  if (!text) return '';
  return text.split(/[\\/]/).pop() || text;
}

function parseToolArguments(argumentsJson: string): Record<string, unknown> {
  if (!argumentsJson) return {};
  try {
    const parsed: unknown = JSON.parse(argumentsJson);
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

/** 办公模式只展示业务可读的"做了什么改动"摘要，不展示原始 JSON / 数据。 */
export function summarizeToolCall(toolName: string, argumentsJson: string): string {
  const args = parseToolArguments(argumentsJson);
  if (!BUILTIN_TOOL_TITLES[toolName]) {
    const keys = Object.keys(args)
      .filter((key) => !/secret|password|token/i.test(key))
      .slice(0, 5);
    return `自定义工具「${toolName}」${keys.length ? `（参数项：${keys.join('、')}）` : ''}；可在编码模式查看参数`;
  }
  const name = toolShortName(toolName);
  const file = fileLabel(args.path) || fileLabel(args.left_path) || fileLabel(args.right_path);
  switch (name) {
    case 'list_sheets':
      return file ? `已查看「${file}」的工作表结构` : '已查看工作表结构';
    case 'read_table':
      return `已读取${file ? `「${file}」` : ''}${args.sheet ? `的「${String(args.sheet)}」` : ''}数据`;
    case 'diff_tables':
      return `已完成两表差异比对${args.key_column ? `（主键：${String(args.key_column)}）` : ''}`;
    case 'write_result':
      return `已生成差异表「${String(args.output_name || '差异表.xlsx')}」`;
    case 'format_summary':
      return '已整理对账结果摘要';
    case 'make_artifact':
      return `已生成文件「${String(args.name || '生成文件')}」`;
    case 'ask_user_question':
      return '已向你提出澄清问题';
    default:
      return '已完成这一处理步骤';
  }
}
