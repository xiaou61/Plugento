import { accessRoute } from '../features/access';
import { aclRoute } from '../features/acl';
import { agentsRoute } from '../features/agents';
import { agentIdentityRoute } from '../features/agent-identity';
import { costRoute } from '../features/cost';
import { evalRoute } from '../features/eval';
import { externalRoute } from '../features/external';
import { a2aRoute } from '../features/a2a';
import { extensionsRoute } from '../features/extensions';
import { gatewayRoute } from '../features/gateway';
import { governanceRoute } from '../features/governance';
import { guardrailsRoute } from '../features/guardrails';
import { securityRoute } from '../features/security';
import { knowledgeRoute } from '../features/knowledge';
import { logsRoute } from '../features/logs';
import { mcpGatewayRoute } from '../features/mcp-gateway';
import { mcpRegistryRoute } from '../features/mcp-registry';
import { membersRoute } from '../features/members';
import { modelsRoute } from '../features/models';
import { observabilityRoute } from '../features/observability';
import { orgRoute } from '../features/org';
import { capacityRoute } from '../features/capacity';
import { performanceRoute } from '../features/performance';
import { promptsRoute } from '../features/prompts';
import { jobsRoute } from '../features/jobs';
import { runsRoute } from '../features/runs';
import { scheduledRoute } from '../features/scheduled';
import { settingsRoute } from '../features/settings';
import { skillsRoute } from '../features/skills';
import { workflowRoute } from '../features/workflow';
import { slotsRoute } from '../features/slots';
import { usageRoute } from '../features/usage';
import { webhooksRoute } from '../features/webhooks';
import { ADMIN_TABS, type AdminFeatureRoute, type AdminMenuGroup, type Tab } from './route-types';

const featureRoutes: AdminFeatureRoute[] = [
  agentsRoute,
  skillsRoute,
  promptsRoute,
  workflowRoute,
  evalRoute,
  knowledgeRoute,
  modelsRoute,
  slotsRoute,
  extensionsRoute,
  gatewayRoute,
  mcpGatewayRoute,
  mcpRegistryRoute,
  externalRoute,
  a2aRoute,
  observabilityRoute,
  runsRoute,
  governanceRoute,
  guardrailsRoute,
  securityRoute,
  agentIdentityRoute,
  scheduledRoute,
  jobsRoute,
  costRoute,
  performanceRoute,
  capacityRoute,
  webhooksRoute,
  usageRoute,
  logsRoute,
  membersRoute,
  orgRoute,
  aclRoute,
  accessRoute,
  settingsRoute,
];

const routeByKey = new Map<Tab, AdminFeatureRoute>(featureRoutes.map((route) => [route.key, route]));

/** 全量路由元数据（按侧栏顺序）；菜单按 capability 过滤，路由全部保留以支持直达 URL。 */
export const ADMIN_ROUTES: AdminFeatureRoute[] = ADMIN_TABS.map((key) => routeByKey.get(key)).filter(
  (route): route is AdminFeatureRoute => route != null,
);

export const ADMIN_MENU_GROUPS: AdminMenuGroup[] = ['智能体', '能力接入', '运行治理', '组织管理'];
