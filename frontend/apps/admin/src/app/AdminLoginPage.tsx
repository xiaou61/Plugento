import { useState } from 'react';
import { useAuth } from '@plugento/app-kit';
import {
  Alert,
  Button,
  DeploymentUnitOutlined,
  Form,
  HistoryOutlined,
  Input,
  LockOutlined,
  LoginShell,
  SsoLoginButtons,
  ThunderboltOutlined,
  UserOutlined,
} from '@plugento/ui';

type LoginValues = { username: string; password: string };

/** 管理端登录页：复用 LoginShell + app-kit 认证状态；仅 ADMIN 可进入管理端。 */
export function AdminLoginPage() {
  const { login, loggingIn, error: authError, logout } = useAuth();
  const [localError, setLocalError] = useState('');

  async function handleLogin(values: LoginValues) {
    setLocalError('');
    try {
      const user = await login(values.username, values.password);
      if (user.role !== 'ADMIN') {
        await logout();
        setLocalError('该账号不是管理员');
      }
    } catch (e) {
      setLocalError(e instanceof Error ? e.message : '登录失败');
    }
  }

  const error = localError || authError;

  return (
    <LoginShell
      eyebrow="PLUGENTO · ADMIN CONSOLE"
      pill="企业 Agent 工作台 · 管理与配置"
      heroTitle={
        <>
          把模型、Agent 与扩展，
          <br />
          收进一个控制台
        </>
      }
      heroDescription="配置模型与运行底座、管理 Agent 与技能市场、安装扩展并追踪每一次运行与操作审计。"
      features={[
        {
          icon: <ThunderboltOutlined />,
          title: '模型与 Agent 配置',
          description: '模型服务、上下文窗口、Agent 与技能组合统一管理',
        },
        {
          icon: <DeploymentUnitOutlined />,
          title: '扩展与运行底座',
          description: '插件生命周期、槽位绑定与外部运行底座按需开启',
        },
        {
          icon: <HistoryOutlined />,
          title: '运行追踪与审计',
          description: '步骤瀑布图、Token 用量与管理员操作日志集中查看',
        },
      ]}
      footnote="Plugento Admin · 微内核 + 14 槽位"
      title="管理员登录"
      subtitle="进入 Plugento 管理端"
      copyright="Plugento · 管理与配置"
    >
      <Form<LoginValues>
        layout="vertical"
        initialValues={{ username: 'admin' }}
        onFinish={(values) => void handleLogin(values)}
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
          进入管理端
        </Button>
        <SsoLoginButtons returnTo="/admin/" />
      </Form>
    </LoginShell>
  );
}
