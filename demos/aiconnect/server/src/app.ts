import { randomUUID } from 'node:crypto';
import cors from 'cors';
import express, { type Request, type Response } from 'express';
import type { ReservationResponse } from '@billing-engine/sdk';
import { simulateAiResponse, type AiMode } from './aiSimulator.js';
import { hashPassword, requireAuth, verifyPassword, type AuthenticatedRequest } from './auth.js';
import { mapBillingError, type BillingClientPort } from './billingService.js';
import { JsonDemoStore, type ChatBillingReceipt, type ChatMessage, type Conversation } from './store.js';

export interface AppDependencies {
  billingClient: BillingClientPort;
  store: JsonDemoStore;
  webOrigin: string;
  appSlug: string;
  metricCode: string;
  billingPortalUrl: string;
}

export function createAiConnectApp(deps: AppDependencies) {
  const { billingClient, store, webOrigin, appSlug, metricCode, billingPortalUrl } = deps;
  const app = express();

  app.use(cors({ origin: webOrigin, credentials: true }));
  app.use(express.json({ limit: '1mb' }));

  app.get('/aiconnect/api/health', (_req: Request, res: Response) => {
    res.json({
      success: true,
      data: {
        service: 'aiconnect-bff',
        status: 'UP',
        appSlug,
        metricCode,
        billingPortalUrl,
      },
    });
  });

  /**
   * Registers an AIConnect user and creates a fresh Billing Engine customer via SDK.
   * Security rule: NEVER allows client-supplied externalCustomerId during public self-registration
   * so one user cannot link themselves to or overwrite another customer's billing identity.
   */
  app.post('/aiconnect/api/auth/register', async (req: Request, res: Response) => {
    const email = typeof req.body?.email === 'string' ? req.body.email.trim().toLowerCase() : '';
    const password = typeof req.body?.password === 'string' ? req.body.password : '';
    const name = typeof req.body?.name === 'string' ? req.body.name.trim() : '';

    if (typeof req.body?.externalCustomerId === 'string' && req.body.externalCustomerId.trim().length > 0) {
      res.status(403).json({
        success: false,
        error: {
          code: 'CLIENT_EXTERNAL_ID_FORBIDDEN',
          message: 'Client-supplied externalCustomerId is not allowed during self-registration',
        },
      });
      return;
    }

    if (!email || !name || password.length < 8) {
      res.status(400).json({
        success: false,
        error: {
          code: 'INVALID_INPUT',
          message: 'Valid email, name, and password (minimum 8 characters) are required',
        },
      });
      return;
    }

    if (store.findUserByEmail(email)) {
      res.status(409).json({
        success: false,
        error: { code: 'EMAIL_EXISTS', message: 'An AIConnect account with this email already exists' },
      });
      return;
    }

    const externalCustomerId = `aic_${randomUUID().replace(/-/g, '').slice(0, 16)}`;

    try {
      await billingClient.upsertCustomer({
        externalCustomerId,
        name,
        email,
        portalPassword: password,
      });
    } catch (err) {
      const mapped = mapBillingError(err);
      res.status(mapped.httpStatus).json({
        success: false,
        error: { code: mapped.code, message: mapped.message },
      });
      return;
    }

    const userId = randomUUID();
    const user = {
      id: userId,
      email,
      name,
      passwordHash: hashPassword(password),
      externalCustomerId,
      createdAt: new Date().toISOString(),
    };
    store.saveUser(user);
    const session = store.createSession(user.id);

    res.status(201).json({
      success: true,
      data: {
        accessToken: session.token,
        user: {
          id: user.id,
          email: user.email,
          name: user.name,
          externalCustomerId: user.externalCustomerId,
        },
      },
    });
  });

  app.post('/aiconnect/api/auth/login', (req: Request, res: Response) => {
    const email = typeof req.body?.email === 'string' ? req.body.email.trim().toLowerCase() : '';
    const password = typeof req.body?.password === 'string' ? req.body.password : '';

    const user = store.findUserByEmail(email);
    if (!user || !verifyPassword(password, user.passwordHash)) {
      res.status(401).json({
        success: false,
        error: { code: 'INVALID_CREDENTIALS', message: 'Invalid AIConnect email or password' },
      });
      return;
    }

    const session = store.createSession(user.id);
    res.json({
      success: true,
      data: {
        accessToken: session.token,
        user: {
          id: user.id,
          email: user.email,
          name: user.name,
          externalCustomerId: user.externalCustomerId,
        },
      },
    });
  });

  app.post('/aiconnect/api/auth/logout', requireAuth(store), (req: AuthenticatedRequest, res: Response) => {
    if (req.sessionToken) {
      store.deleteSession(req.sessionToken);
    }
    res.json({ success: true, data: { loggedOut: true } });
  });

  app.get('/aiconnect/api/me', requireAuth(store), (req: AuthenticatedRequest, res: Response) => {
    const user = req.user!;
    res.json({
      success: true,
      data: {
        user: {
          id: user.id,
          email: user.email,
          name: user.name,
          externalCustomerId: user.externalCustomerId,
        },
        appSlug,
        billingPortalUrl: `${billingPortalUrl}?app=${encodeURIComponent(appSlug)}`,
      },
    });
  });

  /**
   * Fetches live subscription, features, quotas, usage aggregates, and wallet from Billing Engine via SDK.
   * Customer identity comes exclusively from authenticated session (req.user.externalCustomerId).
   */
  app.get('/aiconnect/api/billing-status', requireAuth(store), async (req: AuthenticatedRequest, res: Response) => {
    const user = req.user!;
    try {
      const [entitlements, usage, wallet] = await Promise.all([
        billingClient.checkEntitlements(user.externalCustomerId),
        billingClient.getCustomerUsage(user.externalCustomerId),
        billingClient.getCustomerWallet(user.externalCustomerId, 0, 15),
      ]);
      res.json({
        success: true,
        data: {
          externalCustomerId: user.externalCustomerId,
          metricCode,
          entitlements,
          usage,
          wallet,
          billingPortalUrl: `${billingPortalUrl}?app=${encodeURIComponent(appSlug)}`,
        },
      });
    } catch (err) {
      const mapped = mapBillingError(err);
      res.status(mapped.httpStatus).json({
        success: false,
        error: { code: mapped.code, message: mapped.message },
      });
    }
  });

  app.get('/aiconnect/api/conversations', requireAuth(store), (req: AuthenticatedRequest, res: Response) => {
    const user = req.user!;
    res.json({
      success: true,
      data: store.listConversationsForUser(user.id),
    });
  });

  /**
   * Billable chat request implementing the full Reservation -> AI Process -> Commit / Release lifecycle:
   *   1. Check idempotent execution cache for stable logical requestId
   *   2. Check customer entitlement & subscription via SDK
   *   3. Reserve usage via SDK before AI processing
   *   4. Simulate AI processing (or failure)
   *   5. Commit actual usage on success, or release reservation on failure
   */
  app.post('/aiconnect/api/chat', requireAuth(store), async (req: AuthenticatedRequest, res: Response) => {
    const user = req.user!;
    const prompt = typeof req.body?.prompt === 'string' ? req.body.prompt.trim() : '';
    const mode: AiMode = req.body?.mode === 'advanced' ? 'advanced' : 'basic';
    const conversationId =
      typeof req.body?.conversationId === 'string' && req.body.conversationId.trim()
        ? req.body.conversationId.trim()
        : randomUUID();
    const requestId =
      typeof req.body?.requestId === 'string' && req.body.requestId.trim()
        ? req.body.requestId.trim()
        : randomUUID();
    const simulateFailure = Boolean(req.body?.simulateFailure);

    if (!prompt) {
      res.status(400).json({
        success: false,
        error: { code: 'EMPTY_PROMPT', message: 'Prompt message cannot be empty' },
      });
      return;
    }

    // 1. Check previous logical request state (idempotency & uncertain commit reconciliation)
    const prior = store.findRequestRecord(user.id, requestId);
    if (prior) {
      if (prior.status === 'COMPLETED' && prior.assistantMessage && prior.userMessage) {
        const conv = store.findConversationForUser(prior.conversationId, user.id);
        res.json({
          success: true,
          data: {
            conversationId: prior.conversationId,
            conversation: conv,
            userMessage: prior.userMessage,
            assistantMessage: {
              ...prior.assistantMessage,
              billingReceipt: prior.assistantMessage.billingReceipt
                ? { ...prior.assistantMessage.billingReceipt, duplicate: true }
                : undefined,
            },
            duplicate: true,
          },
        });
        return;
      }

      if (prior.status === 'UNCERTAIN_COMMIT' && prior.reservationId && prior.assistantMessage && prior.userMessage) {
        try {
          const committed = await billingClient.commitReservation(prior.reservationId, {
            actualQuantity: 1,
            commitIdempotencyKey: `commit:${requestId}`,
          });
          const conv = ensureConversation(store, prior.conversationId, user.id, prompt);
          const receipt = toReceipt(committed, metricCode, mode === 'advanced' ? 'advanced_ai' : 'basic_ai', true);
          const assistantMsg: ChatMessage = { ...prior.assistantMessage, billingReceipt: receipt };
          conv.messages.push(prior.userMessage, assistantMsg);
          conv.updatedAt = new Date().toISOString();
          store.createOrUpdateConversation(conv);
          store.saveRequestRecord({
            ...prior,
            status: 'COMPLETED',
            assistantMessage: assistantMsg,
            updatedAt: conv.updatedAt,
          });
          res.json({
            success: true,
            data: {
              conversationId: conv.id,
              conversation: conv,
              userMessage: prior.userMessage,
              assistantMessage: assistantMsg,
              duplicate: true,
            },
          });
          return;
        } catch (err) {
          const mapped = mapBillingError(err);
          res.status(mapped.httpStatus).json({
            success: false,
            error: {
              code: mapped.uncertain ? 'BILLING_COMMIT_UNCERTAIN' : mapped.code,
              message: mapped.uncertain
                ? 'Previous usage commit could not be confirmed yet; retry again safely with the same requestId.'
                : mapped.message,
            },
          });
          return;
        }
      }

      if (prior.status === 'RELEASED') {
        res.status(409).json({
          success: false,
          error: {
            code: 'REQUEST_ALREADY_RELEASED',
            message: 'This request previously failed and its reservation was released. Submit a new message.',
          },
        });
        return;
      }
    }

    const featureCode = mode === 'advanced' ? 'advanced_ai' : 'basic_ai';

    // 2. Check entitlement & active subscription on Billing Engine
    let ent: Awaited<ReturnType<BillingClientPort['checkEntitlements']>>;
    try {
      ent = await billingClient.checkEntitlements(user.externalCustomerId, featureCode);
    } catch (err) {
      const mapped = mapBillingError(err);
      res.status(mapped.httpStatus).json({
        success: false,
        error: { code: mapped.code, message: mapped.message },
      });
      return;
    }

    if (!ent.hasActiveSubscription) {
      res.status(403).json({
        success: false,
        error: {
          code: 'SUBSCRIPTION_INACTIVE',
          message: 'No active Billing Engine subscription found. Ask the developer to assign a plan.',
        },
      });
      return;
    }
    if (!ent.allowed) {
      res.status(403).json({
        success: false,
        error: {
          code: ent.denialReason ?? 'FEATURE_NOT_ENTITLED',
          message: `Feature "${featureCode}" is not included in your current plan (${ent.planName ?? ent.planCode}).`,
        },
      });
      return;
    }

    // 3. Reserve estimated usage BEFORE running AI processing
    let reservation: ReservationResponse;
    try {
      reservation = await billingClient.reserveUsage({
        externalCustomerId: user.externalCustomerId,
        metricCode,
        estimatedQuantity: 1,
        featureCode,
        idempotencyKey: `res:${requestId}`,
      });
    } catch (err) {
      const mapped = mapBillingError(err);
      res.status(mapped.httpStatus).json({
        success: false,
        error: { code: mapped.code, message: mapped.message },
      });
      return;
    }

    if (reservation.status === 'RELEASED' || reservation.status === 'EXPIRED') {
      res.status(409).json({
        success: false,
        error: {
          code: 'RESERVATION_NOT_ACTIVE',
          message: `Reservation is already ${reservation.status}. Submit a new request.`,
        },
      });
      return;
    }

    // 4. Generate simulated AI response (release reservation if AI processing fails)
    let aiResult: { reply: string; actualQuantity: number };
    try {
      aiResult = simulateAiResponse({
        prompt,
        mode,
        customerName: user.name,
        simulateFailure,
      });
    } catch (aiErr) {
      try {
        await billingClient.releaseReservation(reservation.reservationId, {
          releaseIdempotencyKey: `rel:${requestId}`,
          reason: 'AI_PROCESSING_FAILED',
        });
        store.saveRequestRecord({
          requestId,
          userId: user.id,
          conversationId,
          reservationId: reservation.reservationId,
          status: 'RELEASED',
          updatedAt: new Date().toISOString(),
        });
        res.status(500).json({
          success: false,
          error: {
            code: 'AI_PROCESSING_FAILED',
            message: `${aiErr instanceof Error ? aiErr.message : 'AI generation failed'}. Usage reservation ${reservation.reservationId} was released cleanly.`,
          },
          data: { reservationReleased: true, reservationId: reservation.reservationId },
        });
      } catch (relErr) {
        const mappedRel = mapBillingError(relErr);
        res.status(503).json({
          success: false,
          error: {
            code: 'RESERVATION_RELEASE_UNCERTAIN',
            message: `AI processing failed and reservation release returned ${mappedRel.code}; backend TTL sweeper will expire it safely.`,
          },
        });
      }
      return;
    }

    // 5. Prepare candidate messages (held back until commit succeeds)
    const now = new Date().toISOString();
    const userMessage: ChatMessage = {
      id: randomUUID(),
      requestId,
      role: 'user',
      mode,
      content: prompt,
      createdAt: now,
    };
    const draftAssistantMessage: ChatMessage = {
      id: randomUUID(),
      requestId,
      role: 'assistant',
      mode,
      content: aiResult.reply,
      createdAt: now,
    };

    // 6. Commit actual usage via SDK
    let committed: ReservationResponse;
    try {
      committed = await billingClient.commitReservation(reservation.reservationId, {
        actualQuantity: aiResult.actualQuantity,
        commitIdempotencyKey: `commit:${requestId}`,
      });
    } catch (commitErr) {
      const mappedCommit = mapBillingError(commitErr);
      if (mappedCommit.uncertain) {
        // Never report success if commit outcome is unknown; persist state so a retry can commit safely
        store.saveRequestRecord({
          requestId,
          userId: user.id,
          conversationId,
          reservationId: reservation.reservationId,
          status: 'UNCERTAIN_COMMIT',
          userMessage,
          assistantMessage: draftAssistantMessage,
          updatedAt: new Date().toISOString(),
        });
        res.status(503).json({
          success: false,
          error: {
            code: 'BILLING_COMMIT_UNCERTAIN',
            message:
              'Usage commit status could not be verified with the Billing Engine. Retry this request safely without duplicate billing.',
          },
        });
        return;
      }

      // Deterministic commit rejection (e.g., QUOTA_EXCEEDED_ON_COMMIT / INSUFFICIENT_CREDITS_ON_COMMIT): release hold cleanly
      try {
        await billingClient.releaseReservation(reservation.reservationId, {
          releaseIdempotencyKey: `rel:${requestId}`,
          reason: mappedCommit.code,
        });
        store.saveRequestRecord({
          requestId,
          userId: user.id,
          conversationId,
          reservationId: reservation.reservationId,
          status: 'RELEASED',
          updatedAt: new Date().toISOString(),
        });
      } catch {
        // TTL expiration handles any stranded hold
      }

      res.status(mappedCommit.httpStatus).json({
        success: false,
        error: { code: mappedCommit.code, message: mappedCommit.message },
      });
      return;
    }

    // 7. Persist conversation transcript only after committed billing receipt
    const receipt = toReceipt(committed, metricCode, featureCode, committed.duplicate);
    const assistantMessage: ChatMessage = {
      ...draftAssistantMessage,
      billingReceipt: receipt,
    };
    const conv = ensureConversation(store, conversationId, user.id, prompt);
    conv.messages.push(userMessage, assistantMessage);
    conv.updatedAt = new Date().toISOString();
    store.createOrUpdateConversation(conv);
    store.saveRequestRecord({
      requestId,
      userId: user.id,
      conversationId: conv.id,
      reservationId: committed.reservationId,
      status: 'COMPLETED',
      userMessage,
      assistantMessage,
      updatedAt: conv.updatedAt,
    });

    res.json({
      success: true,
      data: {
        conversationId: conv.id,
        conversation: conv,
        userMessage,
        assistantMessage,
        duplicate: committed.duplicate,
      },
    });
  });

  return app;
}

function ensureConversation(store: JsonDemoStore, conversationId: string, userId: string, prompt: string): Conversation {
  const existing = store.findConversationForUser(conversationId, userId);
  if (existing) return existing;
  const now = new Date().toISOString();
  const title = prompt.length > 48 ? `${prompt.slice(0, 48)}...` : prompt;
  return {
    id: conversationId,
    userId,
    title,
    messages: [],
    createdAt: now,
    updatedAt: now,
  };
}

function toReceipt(
  r: ReservationResponse,
  metricCode: string,
  featureCode: string,
  duplicate: boolean
): ChatBillingReceipt {
  return {
    reservationId: r.reservationId,
    eventId: r.eventId,
    metricCode,
    featureCode,
    consumedQuantity: r.committedQuantity ?? r.reservedQuantity,
    remainingQuota: r.remainingQuota,
    walletBalance: r.walletBalance,
    duplicate,
  };
}
