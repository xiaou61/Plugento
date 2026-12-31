import { useEffect } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useAdminRefreshToken } from '../../shared/hooks';
import type { GatewayPrefill } from '../../shared/types';
import '../../shared/ui.css';
import './mcp-gateway.css';
import { McpAppsPanel } from './McpAppsPanel';
import { McpGatewayPanel } from './McpGatewayPanel';

export default function McpGatewayPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const refreshToken = useAdminRefreshToken();
  const state = location.state as { prefill?: GatewayPrefill } | null;
  const prefill = state?.prefill ?? null;
  useEffect(() => {
    if (prefill) {
      // 预填数据消费后清掉路由 state，避免刷新/返回时重复打开登记弹窗
      navigate(location.pathname, { replace: true, state: null });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return (
    <>
      <McpGatewayPanel
        token="session"
        reloadKey={refreshToken}
        prefill={prefill}
        onOpenRun={(runId) => {
          const id = Number(runId);
          if (Number.isFinite(id) && id > 0) navigate(`/runs?runId=${id}`);
        }}
      />
      <McpAppsPanel token="session" />
    </>
  );
}
