import { useMemo, useState, type ReactNode } from 'react';
import { Alert, Button, Card, Divider, Flex, Input, Select, Space, Table, Tag, Typography } from 'antd';

/**
 * A2UI 声明式 UI 渲染器（ADR-0101）：Agent 输出结构化 JSON（组件白名单 + 纯数据），
 * 由本组件用 @plugento/ui 底层组件声明式渲染，不解析 HTML/脚本；用户操作通过 onAction 经统一回传通道返回。
 */
export type A2uiComponent = {
  id: string;
  type: string;
  props?: Record<string, unknown>;
  children?: string[];
};

export type A2uiSpec = {
  version?: string;
  surfaceId?: string;
  title?: string;
  data?: Record<string, unknown>;
  components: A2uiComponent[];
};

export type A2uiAction = {
  action: string;
  payload?: unknown;
  values: Record<string, unknown>;
};

export type A2uiRendererProps = {
  spec: unknown;
  onAction?: (action: A2uiAction) => void;
};

export const A2UI_ALLOWED_TYPES = [
  'Card',
  'Stack',
  'Text',
  'Table',
  'Form',
  'Input',
  'Select',
  'Button',
  'Badge',
  'Alert',
  'Divider',
  'List',
] as const;

const ALLOWED = new Set<string>(A2UI_ALLOWED_TYPES);
const MAX_COMPONENTS = 200;
const MAX_DEPTH = 16;
const PLACEHOLDER = /\{\{\s*([\w.]+)\s*\}\}/g;

export type NormalizedA2ui = {
  spec: A2uiSpec | null;
  errors: string[];
};

/** 校验并规整 A2UI 描述：组件白名单、id 唯一、children 引用存在；非法输入返回空 spec 与错误列表。 */
export function normalizeA2uiSpec(input: unknown): NormalizedA2ui {
  const errors: string[] = [];
  if (!input || typeof input !== 'object' || Array.isArray(input)) {
    return { spec: null, errors: ['spec 必须是 JSON 对象'] };
  }
  const raw = input as Record<string, unknown>;
  const rawComponents = raw.components;
  if (!Array.isArray(rawComponents) || rawComponents.length === 0) {
    return { spec: null, errors: ['spec.components 必须是非空数组'] };
  }
  if (rawComponents.length > MAX_COMPONENTS) {
    errors.push(`组件数量超过 ${MAX_COMPONENTS} 上限，已截断`);
  }
  const components: A2uiComponent[] = [];
  const ids = new Set<string>();
  for (const item of rawComponents.slice(0, MAX_COMPONENTS)) {
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      errors.push('存在非法组件项（非对象）');
      continue;
    }
    const record = item as Record<string, unknown>;
    const id = typeof record.id === 'string' ? record.id.trim() : '';
    const type = typeof record.type === 'string' ? record.type.trim() : '';
    if (!id) {
      errors.push('存在缺少 id 的组件');
      continue;
    }
    if (ids.has(id)) {
      errors.push(`组件 id 重复：${id}`);
      continue;
    }
    if (!ALLOWED.has(type)) {
      errors.push(`不支持的组件类型：${type || '(空)'}`);
      continue;
    }
    ids.add(id);
    const children = Array.isArray(record.children)
      ? record.children.filter((child): child is string => typeof child === 'string' && child.trim().length > 0)
      : undefined;
    components.push({
      id,
      type,
      props:
        record.props && typeof record.props === 'object' && !Array.isArray(record.props)
          ? (record.props as Record<string, unknown>)
          : {},
      children,
    });
  }
  if (components.length === 0) {
    return { spec: null, errors: errors.length > 0 ? errors : ['没有可渲染的组件'] };
  }
  const data =
    raw.data && typeof raw.data === 'object' && !Array.isArray(raw.data) ? (raw.data as Record<string, unknown>) : {};
  return {
    spec: {
      version: typeof raw.version === 'string' ? raw.version : undefined,
      surfaceId: typeof raw.surfaceId === 'string' ? raw.surfaceId : undefined,
      title: typeof raw.title === 'string' ? raw.title : undefined,
      data,
      components,
    },
    errors,
  };
}

function lookup(data: Record<string, unknown>, path: string): unknown {
  let current: unknown = data;
  for (const segment of path.split('.')) {
    if (current && typeof current === 'object' && !Array.isArray(current)) {
      current = (current as Record<string, unknown>)[segment];
    } else {
      return undefined;
    }
  }
  return current;
}

function scalarText(value: unknown): string {
  if (value == null) return '';
  if (typeof value === 'string') return value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  try {
    return JSON.stringify(value);
  } catch {
    return String(value);
  }
}

/** 递归替换字符串中的 {{path}} 占位符（数据缺失替换为空串，不做 HTML 注入）。 */
function interpolate(value: unknown, data: Record<string, unknown>): unknown {
  if (typeof value === 'string') {
    return value.replace(PLACEHOLDER, (_match, path: string) => scalarText(lookup(data, path)));
  }
  if (Array.isArray(value)) {
    return value.map((item) => interpolate(item, data));
  }
  if (value && typeof value === 'object') {
    const out: Record<string, unknown> = {};
    for (const [key, item] of Object.entries(value as Record<string, unknown>)) {
      out[key] = interpolate(item, data);
    }
    return out;
  }
  return value;
}

function asString(value: unknown, fallback = ''): string {
  return typeof value === 'string' ? value : value == null ? fallback : scalarText(value);
}

function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
}

export function A2uiRenderer({ spec: input, onAction }: A2uiRendererProps) {
  const { spec, errors } = useMemo(() => normalizeA2uiSpec(input), [input]);
  const [values, setValues] = useState<Record<string, unknown>>({});
  const byId = useMemo(() => {
    const map = new Map<string, A2uiComponent>();
    spec?.components.forEach((component) => map.set(component.id, component));
    return map;
  }, [spec]);

  if (!spec) {
    return (
      <Alert
        type="warning"
        showIcon
        message="A2UI 声明式界面描述无效"
        description={errors.join('；') || '无法解析界面描述'}
      />
    );
  }

  const data = spec.data ?? {};
  const referenced = new Set<string>();
  spec.components.forEach((component) => component.children?.forEach((child) => referenced.add(child)));
  const root = spec.components.find((component) => !referenced.has(component.id)) ?? spec.components[0];

  const setValue = (bind: string, value: unknown) => {
    if (!bind) return;
    setValues((prev) => ({ ...prev, [bind]: value }));
  };

  const renderNode = (id: string, depth: number, trail: Set<string>): ReactNode => {
    if (depth > MAX_DEPTH) {
      return null;
    }
    const component = byId.get(id);
    if (!component || trail.has(id)) {
      return null;
    }
    const nextTrail = new Set(trail);
    nextTrail.add(id);
    const props = asRecord(interpolate(component.props ?? {}, data));
    const children = (component.children ?? [])
      .map((childId) => renderNode(childId, depth + 1, nextTrail))
      .filter((node) => node != null);

    switch (component.type) {
      case 'Card':
        return (
          <Card key={id} size="small" title={asString(props.title) || undefined} styles={{ body: { padding: 12 } }}>
            <Flex vertical gap={8}>
              {children}
            </Flex>
          </Card>
        );
      case 'Stack':
        return (
          <Flex
            key={id}
            vertical={asString(props.direction, 'column') !== 'row'}
            wrap={props.wrap === true ? 'wrap' : undefined}
            gap={typeof props.gap === 'number' ? props.gap : 8}
            align={asString(props.align) || undefined}
          >
            {children}
          </Flex>
        );
      case 'Text': {
        const text = asString(props.text);
        const variant = asString(props.variant, 'body');
        if (variant === 'title') {
          return (
            <Typography.Title key={id} level={5} style={{ margin: 0 }}>
              {text}
            </Typography.Title>
          );
        }
        return (
          <Typography.Text key={id} type={variant === 'secondary' ? 'secondary' : undefined}>
            {text}
          </Typography.Text>
        );
      }
      case 'Badge':
        return (
          <span key={id}>
            <Tag color={asString(props.color, 'blue')}>{asString(props.text)}</Tag>
          </span>
        );
      case 'Alert': {
        const rawType = asString(props.level, 'info');
        const level = ['success', 'info', 'warning', 'error'].includes(rawType) ? rawType : 'info';
        return (
          <Alert
            key={id}
            type={level as 'success' | 'info' | 'warning' | 'error'}
            showIcon
            message={asString(props.message)}
            description={asString(props.description) || undefined}
          />
        );
      }
      case 'Divider':
        return <Divider key={id} style={{ margin: '4px 0' }} />;
      case 'Input': {
        const bind = asString(props.bind);
        return (
          <Flex key={id} vertical gap={4}>
            {asString(props.label) && <Typography.Text type="secondary">{asString(props.label)}</Typography.Text>}
            <Input
              value={asString(values[bind] ?? props.value)}
              placeholder={asString(props.placeholder) || undefined}
              maxLength={typeof props.maxLength === 'number' ? props.maxLength : undefined}
              onChange={(event) => setValue(bind, event.target.value)}
            />
          </Flex>
        );
      }
      case 'Select': {
        const bind = asString(props.bind);
        const options = Array.isArray(props.options)
          ? props.options
              .map((option) => asRecord(option))
              .map((option) => ({
                label: asString(option.label, asString(option.value)),
                value: asString(option.value),
              }))
          : [];
        return (
          <Flex key={id} vertical gap={4}>
            {asString(props.label) && <Typography.Text type="secondary">{asString(props.label)}</Typography.Text>}
            <Select
              value={values[bind] as string | undefined}
              placeholder={asString(props.placeholder) || undefined}
              options={options}
              onChange={(value) => setValue(bind, value)}
            />
          </Flex>
        );
      }
      case 'Button':
        return (
          <span key={id}>
            <Button
              type={props.primary === false ? 'default' : 'primary'}
              disabled={props.disabled === true}
              onClick={() =>
                onAction?.({
                  action: asString(props.action, 'submit'),
                  payload: props.payload,
                  values,
                })
              }
            >
              {asString(props.text, '提交')}
            </Button>
          </span>
        );
      case 'Form':
        return (
          <Flex key={id} vertical gap={8}>
            {children}
          </Flex>
        );
      case 'List': {
        const items = Array.isArray(props.items) ? props.items : [];
        if (items.length === 0) {
          return (
            <Flex key={id} vertical gap={6}>
              {children}
            </Flex>
          );
        }
        return (
          <Flex key={id} vertical gap={6}>
            {items.map((item, index) => {
              const entry = asRecord(item);
              return (
                <Space key={`${id}-${index}`} size={8} align="start">
                  <Typography.Text>{asString(entry.title ?? item)}</Typography.Text>
                  {asString(entry.description) && (
                    <Typography.Text type="secondary">{asString(entry.description)}</Typography.Text>
                  )}
                </Space>
              );
            })}
          </Flex>
        );
      }
      case 'Table': {
        const rawColumns = Array.isArray(props.columns) ? props.columns.map((column) => asRecord(column)) : [];
        const columns = rawColumns.map((column) => ({
          key: asString(column.key, asString(column.title)),
          title: asString(column.title, asString(column.key)),
          dataIndex: asString(column.dataIndex, asString(column.key)),
          render: (value: unknown) => scalarText(value),
        }));
        const rows = Array.isArray(props.rows) ? props.rows.map((row) => asRecord(row)) : [];
        return (
          <Table
            key={id}
            size="small"
            pagination={false}
            columns={columns}
            dataSource={rows.map((row, index) => ({ __rowKey: index, ...row }))}
            rowKey="__rowKey"
            scroll={{ x: 'max-content' }}
          />
        );
      }
      default:
        return null;
    }
  };

  return (
    <div className="pl-a2ui" data-surface-id={spec.surfaceId}>
      {spec.title && (
        <Typography.Text strong style={{ display: 'block', marginBottom: 8 }}>
          {spec.title}
        </Typography.Text>
      )}
      {errors.length > 0 && errors.length < 20 && (
        <Alert
          type="warning"
          showIcon
          message={`部分界面内容已忽略：${errors.slice(0, 3).join('；')}`}
          style={{ marginBottom: 8 }}
        />
      )}
      <Flex vertical gap={8}>
        {renderNode(root.id, 0, new Set())}
      </Flex>
    </div>
  );
}
