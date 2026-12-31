import { lazy } from 'react';
import { GlobalOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const McpRegistryPage = lazy(() => import('./McpRegistryPage'));

export const mcpRegistryRoute: AdminFeatureRoute = {
  key: 'mcp-registry',
  label: 'MCP 发现',
  group: '能力接入',
  icon: <GlobalOutlined />,
  title: 'MCP 发现',
  subtitle: '只读浏览官方 MCP Registry 与 Server Card，一键预填 MCP 网关登记表单；生成 Plugento 知识库 Server Card',
  capability: 'mcp-gateway',
  component: McpRegistryPage,
};
