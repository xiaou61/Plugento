export type GatewayServerOption = {
  ref: string;
  name: string;
  transport: string;
  enabled: boolean;
  protocolVersion?: string;
  tools: { name: string; description?: string }[];
};

export type GatewayPluginForm = {
  id: string;
  name: string;
  description?: string;
  serverRef: string;
  tools?: string[];
  trustLevel?: string;
};

export type ExtensionConfigField = {
  key: string;
  label: string;
  type: string;
  secret: boolean;
  required: boolean;
  description: string;
  defaultValue: string | null;
  options: string[];
};

export type ExtensionConfigView = {
  extensionId: string;
  fields: ExtensionConfigField[];
  values: Record<string, string>;
  configuredSecrets: string[];
};

export type ExtensionLogView = {
  extensionId: string;
  runtimeState: string;
  enabled: boolean;
  connected: boolean;
  lastError: string | null;
  lines: string[];
};

export type ExtensionVersionView = {
  id: number;
  version: string;
  active: boolean;
  manifestJson: string;
  packagePath: string;
  installedAt: string;
};

export type PluginDraftInput = {
  id: string;
  name: string;
  description?: string;
  version?: string;
  trustLevel?: string;
  toolName: string;
  toolDescription: string;
  inputSchema?: string;
  responseTemplate?: string;
  readOnly?: boolean;
};

export type PluginDraftPreview = {
  id: string;
  manifestJson: string;
  serverPy: string;
  readme: string;
};
