import { useState } from 'react';
import type { ReactNode } from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import type { QueryClient } from '@tanstack/react-query';
import { createAppQueryClient } from './query';
import { AuthProvider } from './auth';
import { CapabilitiesProvider } from './capabilities';

/** 应用统一 Provider 顺序：QueryClient → Auth → Capabilities。 */
export function AppProviders({ children, client }: { children: ReactNode; client?: QueryClient }) {
  const [defaultClient] = useState(createAppQueryClient);
  return (
    <QueryClientProvider client={client ?? defaultClient}>
      <AuthProvider>
        <CapabilitiesProvider>{children}</CapabilitiesProvider>
      </AuthProvider>
    </QueryClientProvider>
  );
}
