import { Suspense } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from '@plugento/app-kit';
import { Flex } from '@plugento/ui';
import { AdminLayout } from '../layout/AdminLayout';
import { AdminLoginPage } from './AdminLoginPage';
import { ADMIN_ROUTES } from './navigation';

function PageLoading() {
  return (
    <Flex align="center" justify="center" style={{ padding: 'var(--pl-space-48)', color: 'var(--pl-ink-muted)' }}>
      加载中…
    </Flex>
  );
}

function AdminShell() {
  const { user, loading } = useAuth();
  if (loading) {
    return (
      <Flex align="center" justify="center" style={{ height: '100%', color: 'var(--pl-ink-muted)' }}>
        加载中…
      </Flex>
    );
  }
  if (!user || user.role !== 'ADMIN') {
    return <AdminLoginPage />;
  }
  return <AdminLayout />;
}

/** 管理端路由表：feature 路由级懒加载 + 未知路径重定向。 */
export function AdminRoutes() {
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/agents" replace />} />
      <Route element={<AdminShell />}>
        {ADMIN_ROUTES.map((route) => {
          const Component = route.component;
          return (
            <Route
              key={route.key}
              path={route.key}
              element={
                <Suspense fallback={<PageLoading />}>
                  <Component />
                </Suspense>
              }
            />
          );
        })}
      </Route>
      <Route path="*" element={<Navigate to="/agents" replace />} />
    </Routes>
  );
}
