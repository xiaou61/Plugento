import { useState } from 'react';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth, useCapabilities, useQueryClient } from '@plugento/app-kit';
import {
  Avatar,
  Button,
  Flex,
  Layout,
  LogoutOutlined,
  Menu,
  ReloadOutlined,
  Typography,
  UserOutlined,
  type MenuProps,
} from '@plugento/ui';
import { ADMIN_MENU_GROUPS, ADMIN_ROUTES } from '../app/navigation';
import type { AdminOutletContext } from '../shared/hooks';
import './admin-layout.css';

/** 管理端统一壳层：侧栏菜单（能力驱动）+ 顶栏（标题/用户/刷新/退出）+ 页面 Outlet。 */
export function AdminLayout() {
  const { user, logout } = useAuth();
  const { capabilities, refresh: refreshCapabilities } = useCapabilities();
  const queryClient = useQueryClient();
  const location = useLocation();
  const navigate = useNavigate();
  const [refreshToken, setRefreshToken] = useState(0);

  if (!user) {
    return null;
  }

  const normalizedPath = location.pathname.startsWith('/admin')
    ? location.pathname.slice('/admin'.length)
    : location.pathname;
  const tabKey = normalizedPath.split('/').filter(Boolean)[0] ?? 'agents';
  const currentRoute = ADMIN_ROUTES.find((route) => route.key === tabKey) ?? ADMIN_ROUTES[0];

  const menuItems = ADMIN_MENU_GROUPS.map((group) => {
    const children = ADMIN_ROUTES.filter(
      (route) => route.group === group && (!route.capability || capabilities.has(route.capability)),
    ).map((route) => ({ key: route.key, label: route.label, icon: route.icon }));
    return children.length > 0 ? { type: 'group' as const, label: group, children } : null;
  }).filter(Boolean) as MenuProps['items'];

  function refresh() {
    setRefreshToken((token) => token + 1);
    void refreshCapabilities();
    void queryClient.invalidateQueries();
  }

  const outletContext: AdminOutletContext = { refreshToken };

  return (
    <Layout className="plugento-admin-shell">
      <Layout.Sider width={228} theme="light" className="plugento-admin-sider" breakpoint="lg" collapsedWidth={64}>
        <div className="plugento-admin-logo">
          <Avatar shape="square" size={30} className="plugento-brand-avatar">
            P
          </Avatar>
          <span>Plugento 管理端</span>
        </div>
        <Menu
          mode="inline"
          selectedKeys={[tabKey]}
          items={menuItems}
          onClick={({ key }) => navigate(`/${key}`)}
          className="plugento-admin-menu"
        />
      </Layout.Sider>
      <Layout style={{ minWidth: 0 }}>
        <Layout.Header className="plugento-admin-header">
          <div className="plugento-admin-header-inner">
            <div className="plugento-admin-heading">
              <Typography.Title level={4}>{currentRoute?.title}</Typography.Title>
              <Typography.Text type="secondary" className="plugento-admin-subtitle">
                {currentRoute?.subtitle}
              </Typography.Text>
            </div>
            <Flex align="center" gap="var(--pl-space-8)" className="plugento-admin-header-actions">
              <div className="plugento-admin-user" title={`${user.displayName}（${user.username}）`}>
                <Avatar size={32} className="plugento-admin-user-avatar">
                  {user.displayName.trim().slice(0, 1) || <UserOutlined />}
                </Avatar>
                <div className="plugento-admin-user-text">
                  <span className="plugento-admin-user-name">{user.displayName}</span>
                  <span className="plugento-admin-user-account">{user.username}</span>
                </div>
              </div>
              <Button icon={<ReloadOutlined />} onClick={refresh}>
                刷新
              </Button>
              <Button icon={<LogoutOutlined />} onClick={() => void logout()}>
                退出
              </Button>
            </Flex>
          </div>
        </Layout.Header>
        <Layout.Content className="plugento-admin-content">
          <div className="plugento-admin-page">
            <Outlet context={outletContext} />
          </div>
        </Layout.Content>
      </Layout>
    </Layout>
  );
}
