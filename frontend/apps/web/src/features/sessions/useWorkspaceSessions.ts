import { useEffect, useRef, useState } from 'react';
import { apiRequest, type Agent, type Session, type Skill } from '@plugento/core';
import { sessionsApi } from './api';

/** 工作台会话侧栏数据：会话、Agent、技能与分组折叠状态，以及会话历史搜索。 */
export function useWorkspaceSessions() {
  const [sessions, setSessions] = useState<Session[]>([]);
  const [agents, setAgents] = useState<Agent[]>([]);
  const [skills, setSkills] = useState<Skill[]>([]);
  const [selectedAgentId, setSelectedAgentId] = useState<number | null>(null);
  const [collapsedAgents, setCollapsedAgents] = useState<Record<number, boolean>>({});
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState<Session[] | null>(null);
  const [searching, setSearching] = useState(false);
  const tokenRef = useRef<string | null>(null);

  useEffect(() => {
    const q = searchQuery.trim();
    if (!q) {
      setSearchResults(null);
      setSearching(false);
      return;
    }
    const activeToken = tokenRef.current;
    if (!activeToken) return;
    setSearching(true);
    const timer = setTimeout(() => {
      sessionsApi
        .search(activeToken, q)
        .then((result) => setSearchResults(result.items))
        .catch(() => setSearchResults([]))
        .finally(() => setSearching(false));
    }, 300);
    return () => clearTimeout(timer);
  }, [searchQuery]);

  async function loadSessions(activeToken: string) {
    tokenRef.current = activeToken;
    const result = await sessionsApi.list(activeToken);
    setSessions(result.items);
    return result;
  }

  async function loadSkills(activeToken: string) {
    try {
      const list = await apiRequest<Skill[]>('/api/v1/skills', activeToken);
      setSkills(list);
    } catch {
      setSkills([]);
    }
  }

  async function loadAgents(activeToken: string) {
    tokenRef.current = activeToken;
    try {
      const list = await apiRequest<Agent[]>('/api/v1/agents', activeToken);
      setAgents(list);
      return list;
    } catch {
      setAgents([]);
      return [] as Agent[];
    }
  }

  function reset() {
    setSessions([]);
    setAgents([]);
    setSkills([]);
    setSelectedAgentId(null);
    setCollapsedAgents({});
    setSearchQuery('');
    setSearchResults(null);
    setSearching(false);
  }

  return {
    sessions,
    agents,
    skills,
    selectedAgentId,
    setSelectedAgentId,
    collapsedAgents,
    setCollapsedAgents,
    loadSessions,
    loadSkills,
    loadAgents,
    searchQuery,
    setSearchQuery,
    searchResults,
    searching,
    reset,
  };
}
