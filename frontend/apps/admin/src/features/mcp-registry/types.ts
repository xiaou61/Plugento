export type RegistryServer = {
  registryId: string;
  name: string;
  description: string;
  version: string;
  source: string;
  trustLevel: string;
  verified: boolean;
  transport: string;
  url: string;
  command: string[];
  requiredConfig: string[];
  secretConfig: string[];
  repositoryUrl: string;
  homepageUrl: string;
  prefillRef: string;
  updatedAt: string;
};

export type RegistrySearchResult = {
  items: RegistryServer[];
  available: boolean;
  degraded: boolean;
  stale: boolean;
  nextCursor: string | null;
  message: string | null;
  source: string;
};
