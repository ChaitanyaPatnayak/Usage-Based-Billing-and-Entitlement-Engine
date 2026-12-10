import { useState } from 'react';
import { useCustomerAuth } from '../../auth/customerAuth';
import { ErrorBanner } from '../ui/ErrorBanner';
import { StatusBadge } from '../ui/StatusBadge';
import { SuccessBanner } from '../ui/SuccessBanner';
import { formatCurrency, formatDateTime, shortId } from '../../lib/format';
import type { PaymentResponse } from '../../types/api';

declare global {
  interface Window {
    Razorpay?: new (options: Record<string, unknown>) => { open: () => void };
  }
}

function loadRazorpayScript(): Promise<boolean> {
  if (typeof window.Razorpay === 'function') return Promise.resolve(true);
  return new Promise((resolve) => {
    const script = document.createElement('script');
    script.src = 'https://checkout.razorpay.com/v1/checkout.js';
    script.async = true;
    script.onload = () => resolve(true);
    script.onerror = () => resolve(false);
    document.body.appendChild(script);
  });
}

export function CheckoutModal({
  payment,
  simulatorMode,
  onUpdated,
  onClose,
}: {
  payment: PaymentResponse | null;
  simulatorMode: boolean;
  onUpdated: (updated: PaymentResponse) => Promise<void> | void;
  onClose: () => void;
}) {
  const { api, customer } = useCustomerAuth();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  // Manual Razorpay signature verification fallback when simulatorMode === false
  const [manualPaymentId, setManualPaymentId] = useState('');
  const [manualSignature, setManualSignature] = useState('');

  if (!payment || !api) return null;

  const isTerminal =
    payment.status === 'SUCCEEDED' ||
    payment.status === 'CANCELLED' ||
    payment.status === 'EXPIRED' ||
    payment.status === 'FAILED_INIT' ||
    payment.status === 'REFUND_PENDING' ||
    payment.status === 'REFUNDED';

  const canAct = payment.status === 'PENDING' || payment.status === 'ATTEMPTED';

  const handleSimulate = async (outcome: 'SUCCESS' | 'FAILED') => {
    setBusy(true);
    setError(null);
    setStatusMessage(null);
    try {
      const res = await api.simulatePayment(payment.id, outcome);
      setStatusMessage(
        outcome === 'SUCCESS'
          ? `Payment verified & settled (${res.successfulProviderPaymentId}).`
          : 'Simulated failed payment attempt recorded cleanly. You may retry or cancel.'
      );
      await onUpdated(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const handleCancel = async () => {
    setBusy(true);
    setError(null);
    setStatusMessage(null);
    try {
      const res = await api.cancelPayment(payment.id);
      setStatusMessage('Checkout cancelled cleanly.');
      await onUpdated(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const handleRazorpayOpen = async () => {
    if (!payment.providerOrderId) return;
    setBusy(true);
    setError(null);
    const loaded = await loadRazorpayScript();
    if (!loaded || typeof window.Razorpay !== 'function') {
      setBusy(false);
      setError(new Error('Unable to load Razorpay Checkout.js script. You can verify manually below.'));
      return;
    }

    const rzp = new window.Razorpay({
      key: payment.razorpayKeyId,
      amount: payment.amountInPaise,
      currency: payment.currency,
      name: 'Billing Engine Portal',
      description:
        payment.purpose === 'CREDIT_TOPUP' ? 'Prepaid Wallet Credit Top-Up' : 'Invoice Settlement',
      order_id: payment.providerOrderId,
      prefill: {
        name: customer?.name,
        email: customer?.email,
      },
      handler: async (response: {
        razorpay_order_id: string;
        razorpay_payment_id: string;
        razorpay_signature: string;
      }) => {
        try {
          const verified = await api.verifyPayment({
            providerOrderId: response.razorpay_order_id,
            providerPaymentId: response.razorpay_payment_id,
            providerSignature: response.razorpay_signature,
          });
          setStatusMessage(`Payment verified (${verified.successfulProviderPaymentId}).`);
          await onUpdated(verified);
        } catch (err) {
          setError(err);
        } finally {
          setBusy(false);
        }
      },
      modal: {
        ondismiss: () => setBusy(false),
      },
    });
    rzp.open();
  };

  const handleManualVerify = async () => {
    if (!payment.providerOrderId || !manualPaymentId.trim() || !manualSignature.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const verified = await api.verifyPayment({
        providerOrderId: payment.providerOrderId,
        providerPaymentId: manualPaymentId.trim(),
        providerSignature: manualSignature.trim(),
      });
      setStatusMessage(`Payment verified (${verified.successfulProviderPaymentId}).`);
      await onUpdated(verified);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4">
      <div className="bg-white border border-slate-200 rounded-2xl shadow-xl max-w-lg w-full p-6 space-y-5 max-h-[90vh] overflow-y-auto">
        <div className="flex items-start justify-between gap-3 border-b border-slate-100 pb-3">
          <div>
            <div className="flex items-center gap-2">
              <h3 className="text-lg font-bold text-slate-900">Self-Service Checkout</h3>
              <StatusBadge status={payment.status} />
            </div>
            <p className="text-xs font-mono text-slate-500 mt-0.5">
              Order: {payment.providerOrderId ?? shortId(payment.id)} · {payment.purpose}
            </p>
          </div>
          <button
            type="button"
            disabled={busy}
            onClick={onClose}
            className="text-xs font-medium text-slate-500 hover:text-slate-800"
          >
            Close
          </button>
        </div>

        <ErrorBanner error={error} />
        <SuccessBanner message={statusMessage} onDismiss={() => setStatusMessage(null)} />

        <div className="bg-slate-50 border border-slate-200 rounded-xl p-4 space-y-1.5 text-sm">
          <div className="flex justify-between">
            <span className="text-slate-600">Amount Due</span>
            <span className="font-mono font-bold text-slate-900">
              {formatCurrency(payment.amount, payment.currency)} ({payment.amountInPaise} paise)
            </span>
          </div>
          <div className="flex justify-between text-xs text-slate-500">
            <span>Gateway Mode</span>
            <span>{simulatorMode ? 'Razorpay Simulator Mode' : 'Razorpay Sandbox / Live Mode'}</span>
          </div>
          <div className="flex justify-between text-xs text-slate-500">
            <span>Expires At</span>
            <span>{formatDateTime(payment.expiresAt)}</span>
          </div>
          {payment.duplicate && (
            <div className="text-xs text-indigo-700 pt-1">
              Resumed existing active checkout order idempotently.
            </div>
          )}
          {payment.lastFailureReason && (
            <div className="text-xs text-rose-700 pt-1">
              Last Attempt Note: {payment.lastFailureReason}
            </div>
          )}
        </div>

        {payment.attempts.length > 0 && (
          <div className="space-y-1.5">
            <div className="text-xs font-semibold uppercase text-slate-500">Payment Attempts</div>
            <div className="space-y-1">
              {payment.attempts.map((a) => (
                <div
                  key={a.id}
                  className="flex items-center justify-between text-xs border border-slate-200 rounded-lg px-3 py-2"
                >
                  <div>
                    <span className="font-mono text-slate-800">{a.providerPaymentId}</span>
                    {a.failureReason && <span className="text-rose-600 ml-2">({a.failureReason})</span>}
                  </div>
                  <StatusBadge status={a.status} />
                </div>
              ))}
            </div>
          </div>
        )}

        {canAct && simulatorMode && (
          <div className="space-y-3 border-t border-slate-100 pt-3">
            <p className="text-xs text-slate-600">
              Simulator actions execute the full backend HMAC signature verification, provider payment validation, webhook pipeline, and wallet/invoice settlement.
            </p>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleSimulate('SUCCESS')}
                className="flex-1 px-4 py-2.5 rounded-lg bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 disabled:opacity-50"
              >
                {busy ? 'Processing...' : 'Complete Payment (Simulated)'}
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleSimulate('FAILED')}
                className="px-3.5 py-2.5 rounded-lg border border-amber-300 bg-amber-50 text-amber-800 text-sm font-medium hover:bg-amber-100 disabled:opacity-50"
              >
                Simulate Failed Attempt
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleCancel()}
                className="px-3.5 py-2.5 rounded-lg border border-slate-300 text-slate-700 text-sm font-medium hover:bg-slate-50 disabled:opacity-50"
              >
                Cancel Order
              </button>
            </div>
          </div>
        )}

        {canAct && !simulatorMode && (
          <div className="space-y-4 border-t border-slate-100 pt-3">
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleRazorpayOpen()}
                className="flex-1 px-4 py-2.5 rounded-lg bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 disabled:opacity-50"
              >
                {busy ? 'Awaiting Razorpay...' : 'Pay with Razorpay Test Checkout'}
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleCancel()}
                className="px-3.5 py-2.5 rounded-lg border border-slate-300 text-slate-700 text-sm font-medium hover:bg-slate-50 disabled:opacity-50"
              >
                Cancel Order
              </button>
            </div>

            <div className="bg-slate-50 border border-slate-200 rounded-lg p-3 space-y-2">
              <div className="text-[11px] font-medium text-slate-600">
                Or verify Razorpay signature callback manually:
              </div>
              <input
                type="text"
                placeholder="razorpay_payment_id"
                value={manualPaymentId}
                onChange={(e) => setManualPaymentId(e.target.value)}
                className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white font-mono text-xs"
              />
              <input
                type="text"
                placeholder="razorpay_signature"
                value={manualSignature}
                onChange={(e) => setManualSignature(e.target.value)}
                className="w-full px-2.5 py-1.5 rounded border border-slate-300 bg-white font-mono text-xs"
              />
              <button
                type="button"
                disabled={busy || !manualPaymentId.trim() || !manualSignature.trim()}
                onClick={() => void handleManualVerify()}
                className="px-3 py-1.5 rounded bg-slate-800 text-white text-xs font-medium hover:bg-slate-900 disabled:opacity-40"
              >
                Verify Signature
              </button>
            </div>
          </div>
        )}

        {isTerminal && (
          <div className="flex justify-end pt-2">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-lg bg-slate-900 text-white text-sm font-medium hover:bg-slate-800"
            >
              Done
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
