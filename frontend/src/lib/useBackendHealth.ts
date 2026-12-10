import { useEffect, useState } from 'react';
import { systemApi } from '../api/billingApi';

export function useBackendHealth() {
  const [status, setStatus] = useState<'CHECKING' | 'UP' | 'OFFLINE'>('CHECKING');

  useEffect(() => {
    let mounted = true;
    const check = () => {
      systemApi
        .health()
        .then((res) => {
          if (mounted) setStatus(res.status === 'UP' ? 'UP' : 'OFFLINE');
        })
        .catch(() => {
          if (mounted) setStatus('OFFLINE');
        });
    };
    check();
    const timer = window.setInterval(check, 30_000);
    return () => {
      mounted = false;
      window.clearInterval(timer);
    };
  }, []);

  return status;
}
