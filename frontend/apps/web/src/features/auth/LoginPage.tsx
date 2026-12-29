import {
  Alert,
  Button,
  DeploymentUnitOutlined,
  Form,
  Input,
  LockOutlined,
  LoginShell,
  RobotOutlined,
  SsoLoginButtons,
  Typography,
  UserOutlined,
} from '@plugento/ui';
import type { LoginValues } from './types';

export function LoginPage({
  error,
  loggingIn,
  onLogin,
}: {
  error: string;
  loggingIn: boolean;
  onLogin: (values: LoginValues) => void;
}) {
  return (
    <LoginShell
      eyebrow="PLUGENTO · AI WORKSPACE"
      pill="插件化的企业 Agent 工作台"
      heroTitle={
        <>
          把企业系统接成插件，
          <br />
          用一句话把活干完
        </>
      }
      heroDescription="上传 Excel、选择技能、交给 Agent 执行；工具调用前确认，过程与结果全程可追踪。"
      features={[
        {
          icon: <DeploymentUnitOutlined />,
          title: '14 个可替换槽位',
          description: 'Harness、模型、工具、存储与策略全部可插拔',
        },
        {
          icon: <RobotOutlined />,
          title: '多 Agent 与技能市场',
          description: '按 Agent 组合技能，在会话里流式协作',
        },
        {
          icon: <LockOutlined />,
          title: '安全可控',
          description: '敏感操作二次确认、审计日志与运行追踪',
        },
      ]}
      footnote="微内核 + 14 槽位 + 多语言 SDK"
      title="欢迎回来"
      subtitle="登录企业 Agent 工作台"
      copyright="Plugento · 企业 Agent 工作台"
    >
      <Form<LoginValues>
        layout="vertical"
        initialValues={{ username: 'admin' }}
        onFinish={onLogin}
        requiredMark={false}
      >
        <Form.Item name="username" label="用户名" rules={[{ required: true, message: '请输入用户名' }]}>
          <Input size="large" prefix={<UserOutlined />} placeholder="请输入用户名" autoComplete="username" />
        </Form.Item>
        <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
          <Input.Password
            size="large"
            prefix={<LockOutlined />}
            placeholder="请输入密码"
            autoComplete="current-password"
          />
        </Form.Item>
        {error && (
          <Form.Item>
            <Alert type="error" showIcon message={error} />
          </Form.Item>
        )}
        <Button type="primary" htmlType="submit" block size="large" loading={loggingIn}>
          进入工作台
        </Button>
        <SsoLoginButtons returnTo="/" />
        {import.meta.env.DEV && (
          <Typography.Text
            type="secondary"
            style={{
              display: 'block',
              marginTop: 'var(--pl-space-12)',
              textAlign: 'center',
              fontSize: 'var(--pl-font-sm)',
            }}
          >
            开发环境种子账号：admin / plugento-dev
          </Typography.Text>
        )}
      </Form>
    </LoginShell>
  );
}
