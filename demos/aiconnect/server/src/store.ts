import fs from 'node:fs';
import path from 'node:path';
import { randomUUID } from 'node:crypto';

export interface LocalUser {
  id: string;
  email: string;
  name: string;
  passwordHash: string;
  externalCustomerId: string;
  createdAt: string;
}

export interface LocalSession {
  token: string;
  userId: string;
  createdAt: string;
  expiresAt: string;
}

export interface ChatBillingReceipt {
  reservationId: string;
  eventId: string | null;
  metricCode: string;
  featureCode: string;
  consumedQuantity: number;
  remainingQuota: number | null;
  walletBalance: number | null;
  duplicate: boolean;
}

export interface ChatMessage {
  id: string;
  requestId: string;
  role: 'user' | 'assistant' | 'system_error';
  mode: 'basic' | 'advanced';
  content: string;
  billingReceipt?: ChatBillingReceipt;
  errorCode?: string;
  createdAt: string;
}

export interface Conversation {
  id: string;
  userId: string;
  title: string;
  messages: ChatMessage[];
  createdAt: string;
  updatedAt: string;
}

export interface RequestExecutionRecord {
  requestId: string;
  userId: string;
  conversationId: string;
  reservationId?: string;
  status: 'COMPLETED' | 'RELEASED' | 'UNCERTAIN_COMMIT';
  assistantMessage?: ChatMessage;
  userMessage?: ChatMessage;
  updatedAt: string;
}

interface StoreData {
  users: LocalUser[];
  sessions: LocalSession[];
  conversations: Conversation[];
  requests: RequestExecutionRecord[];
}

const EMPTY_STORE: StoreData = {
  users: [],
  sessions: [],
  conversations: [],
  requests: [],
};

/**
 * Local JSON store exclusively for AIConnect demo users, sessions, and chat transcripts.
 * Never stores Billing Engine API keys, balances, subscriptions, or billing ledgers.
 */
export class JsonDemoStore {
  private readonly filePath: string;
  private data: StoreData;

  constructor(filePath: string) {
    this.filePath = filePath;
    this.data = this.readFromDisk();
  }

  private readFromDisk(): StoreData {
    if (!fs.existsSync(this.filePath)) {
      return structuredClone(EMPTY_STORE);
    }
    const raw = fs.readFileSync(this.filePath, 'utf8');
    if (!raw.trim()) return structuredClone(EMPTY_STORE);
    const parsed = JSON.parse(raw) as Partial<StoreData>;
    return {
      users: parsed.users ?? [],
      sessions: parsed.sessions ?? [],
      conversations: parsed.conversations ?? [],
      requests: parsed.requests ?? [],
    };
  }

  private persist(): void {
    fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
    const tmp = `${this.filePath}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), 'utf8');
    fs.renameSync(tmp, this.filePath);
  }

  findUserByEmail(email: string): LocalUser | undefined {
    const norm = email.trim().toLowerCase();
    return this.data.users.find((u) => u.email.toLowerCase() === norm);
  }

  findUserById(id: string): LocalUser | undefined {
    return this.data.users.find((u) => u.id === id);
  }

  saveUser(user: LocalUser): void {
    const idx = this.data.users.findIndex((u) => u.id === user.id);
    if (idx >= 0) {
      this.data.users[idx] = user;
    } else {
      this.data.users.push(user);
    }
    this.persist();
  }

  createSession(userId: string): LocalSession {
    const now = Date.now();
    const session: LocalSession = {
      token: `aic_${randomUUID().replace(/-/g, '')}`,
      userId,
      createdAt: new Date(now).toISOString(),
      expiresAt: new Date(now + 24 * 60 * 60 * 1000).toISOString(),
    };
    this.data.sessions = this.data.sessions.filter((s) => new Date(s.expiresAt).getTime() > now);
    this.data.sessions.push(session);
    this.persist();
    return session;
  }

  findValidSession(token: string): { session: LocalSession; user: LocalUser } | undefined {
    const now = Date.now();
    const session = this.data.sessions.find(
      (s) => s.token === token && new Date(s.expiresAt).getTime() > now
    );
    if (!session) return undefined;
    const user = this.findUserById(session.userId);
    if (!user) return undefined;
    return { session, user };
  }

  deleteSession(token: string): void {
    this.data.sessions = this.data.sessions.filter((s) => s.token !== token);
    this.persist();
  }

  listConversationsForUser(userId: string): Conversation[] {
    return this.data.conversations
      .filter((c) => c.userId === userId)
      .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  }

  findConversationForUser(conversationId: string, userId: string): Conversation | undefined {
    return this.data.conversations.find((c) => c.id === conversationId && c.userId === userId);
  }

  createOrUpdateConversation(conv: Conversation): void {
    const idx = this.data.conversations.findIndex((c) => c.id === conv.id && c.userId === conv.userId);
    if (idx >= 0) {
      this.data.conversations[idx] = conv;
    } else {
      this.data.conversations.push(conv);
    }
    this.persist();
  }

  findRequestRecord(userId: string, requestId: string): RequestExecutionRecord | undefined {
    return this.data.requests.find((r) => r.userId === userId && r.requestId === requestId);
  }

  saveRequestRecord(record: RequestExecutionRecord): void {
    const idx = this.data.requests.findIndex(
      (r) => r.userId === record.userId && r.requestId === record.requestId
    );
    if (idx >= 0) {
      this.data.requests[idx] = record;
    } else {
      this.data.requests.push(record);
    }
    this.persist();
  }
}
