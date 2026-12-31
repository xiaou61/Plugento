import { useNavigate } from 'react-router-dom';
import { useAdminRefreshToken } from '../../shared/hooks';
import '../../shared/ui.css';
import './mcp-gateway.css';
import { McpAppsPanel } from './McpAppsPanel';
import { McpGatewayPanel } from './McpGatewayPanel';

export default function McpGatewayPage() {
  const navigate = useNavigate();
  const refreshToken = useAdminRefreshToken();
  return (
    <>
      <McpGatewayPanel
        token="session"
        reloadKey={refreshToken}
        onOpenRun={(runId) => {
          const id = Number(runId);
          if (Number.isFinite(id) && id > 0) navigate(`/runs?runId=${id}`);
        }}
      />
      <McpAppsPanel token="session" />
    </>
  );
}
