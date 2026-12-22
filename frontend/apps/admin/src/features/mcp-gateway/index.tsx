import { lazy } from 'react';
import { ApiOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const McpGatewayPage = lazy(() => import('./McpGatewayPage'));

export const mcpGatewayRoute: AdminFeatureRoute = {
  key: 'mcp-gateway',
  label: 'MCP 网关',
  group: '能力接入',
  icon: <ApiOutlined />,
  title: 'MCP 网关',
  subtitle: 'MCP Server 登记与工具代理：远程 HTTP / 网关托管 stdio、凭据注入与调用日志',
  capability: 'mcp-gateway',
  component: McpGatewayPage,
};
