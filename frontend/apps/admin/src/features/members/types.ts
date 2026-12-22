export type MemberView = {
  id: number;
  username: string;
  displayName: string;
  role: string;
  workspaceId: number;
};

export type MemberForm = {
  username: string;
  password: string;
  displayName: string;
  role: string;
};
