import type { ExternalAgentView } from '../../shared/types';

export type { ExternalAgentView };

export type ExternalAgentStatus = {
  enabled: boolean;
  sandboxModes: string[];
  permissionModes: string[];
  defaultSandboxMode: string;
  dockerNetwork: string;
};

export type ExternalAgentForm = {
  runtimeKey: string;
  name: string;
  icon?: string;
  category?: string;
  description?: string;
  command: string;
  sandboxMode: string;
  sandboxImage?: string;
  permissionMode: string;
  env?: string;
  secretEnv?: string;
  enabled?: boolean;
};
