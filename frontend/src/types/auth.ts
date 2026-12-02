export type RoleName =
  | 'ADMIN'
  | 'OPERATIONS_MANAGER'
  | 'INVENTORY_MANAGER'
  | 'FINANCE_MANAGER'
  | 'VIEWER';

export interface UserProfile {
  id: string;
  email: string;
  fullName: string;
  active: boolean;
  roles: RoleName[];
  lastLoginAt?: string | null;
  passwordChangedAt?: string | null;
  createdAt?: string | null;
}

export interface TokenSessionResponse {
  tokenType: string;
  accessToken: string;
  expiresInSeconds: number;
  user: UserProfile;
}

export interface RoleItem {
  id: string;
  name: RoleName;
  description: string;
}

export interface SecurityAuditEventItem {
  id: string;
  eventType: string;
  actorUserId?: string | null;
  actorEmail?: string | null;
  targetUserId?: string | null;
  targetEmail?: string | null;
  outcome: string;
  reason?: string | null;
  correlationId?: string | null;
  clientIp?: string | null;
  occurredAt: string;
}

export interface CreateUserPayload {
  email: string;
  fullName: string;
  password: string;
  roles: RoleName[];
}
