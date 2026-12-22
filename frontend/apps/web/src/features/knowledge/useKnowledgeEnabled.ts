import { useEffect, useState } from 'react';
import { apiRequest } from '@plugento/core';

/** 工作台知识能力开关（来自 `/api/v1/capabilities`）。 */
export function useKnowledgeEnabled(token: string | null): boolean {
  const [knowledgeEnabled, setKnowledgeEnabled] = useState(false);

  useEffect(() => {
    if (!token) {
      setKnowledgeEnabled(false);
      return;
    }
    let active = true;
    apiRequest<{ capabilities: string[] }>('/api/v1/capabilities', token)
      .then((caps) => {
        if (active) setKnowledgeEnabled(Array.isArray(caps.capabilities) && caps.capabilities.includes('knowledge'));
      })
      .catch(() => {
        if (active) setKnowledgeEnabled(false);
      });
    return () => {
      active = false;
    };
  }, [token]);

  return knowledgeEnabled;
}
