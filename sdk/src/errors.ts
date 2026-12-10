export class BillingEngineError extends Error {
  public readonly httpStatus: number;
  public readonly code: string;

  constructor(httpStatus: number, code: string, message: string) {
    super(message);
    this.name = 'BillingEngineError';
    this.httpStatus = httpStatus;
    this.code = code;
  }

  get isQuotaExceeded(): boolean {
    return this.code === 'QUOTA_EXCEEDED' || this.code === 'QUOTA_EXCEEDED_ON_COMMIT';
  }

  get isInsufficientCredits(): boolean {
    return this.code === 'INSUFFICIENT_CREDITS' || this.code === 'INSUFFICIENT_CREDITS_ON_COMMIT';
  }

  get isNotEntitled(): boolean {
    return this.code === 'FEATURE_NOT_ENTITLED' || this.code === 'SUBSCRIPTION_INACTIVE';
  }

  get isRetryable(): boolean {
    return (
      this.httpStatus === 0 ||
      this.httpStatus === 429 ||
      this.httpStatus >= 500 ||
      (this.httpStatus === 409 && this.code === 'LOCK_CONTENTION')
    );
  }
}
