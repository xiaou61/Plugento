import { useMemo } from 'react';
import { useAuth } from '@plugento/app-kit';
import { GatewayAdminPanel, GatewayClient, GatewayClientProvider } from '@plugento/gateway-admin';
import '@plugento/gateway-admin/styles.css';

export default function GatewayPage() {
  const { logout } = useAuth();
  const client = useMemo(
    () =>
      new GatewayClient({
        baseUrl: '/api/v1/admin/gateway',
        getToken: () => '',
        onUnauthorized: () => {
          void logout();
        },
      }),
    [logout],
  );
  return (
    <GatewayClientProvider client={client}>
      <GatewayAdminPanel />
    </GatewayClientProvider>
  );
}
