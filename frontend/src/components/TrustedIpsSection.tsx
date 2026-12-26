import { useState, type FormEvent } from 'react';
import { createTrustedIp, deleteTrustedIp, listTrustedIps } from '../api/trustedIps';
import { errorMessage } from '../api/client';
import { usePolling } from '../hooks/usePolling';
import type { TrustedIp } from '../types';

// Tek IP (aralık yok); asıl doğrulama Manager'da
const IP_PATTERN = /^[0-9a-fA-F:.]{2,45}$/;

const durations = [
  { label: '1 hour', hours: 1 },
  { label: '24 hours', hours: 24 },
  { label: '7 days', hours: 168 },
];

const fieldClass =
  'bg-background border border-border rounded px-3 py-1.5 font-body-sm text-body-sm focus:outline-none focus:border-primary-container';

/**
 * Madde 18b: kısmi güven. Allowlist'ten farkı: yalnız SKIP TRUSTED işaretli kurallar (tarama, giriş denemesi,
 * anomali) bu IP'yi banlamaz; SQLi, scan-rce ve sanal yamalar yine banlar.
 */
export function TrustedIpsSection() {
  const { data: items, loading, error, refresh } = usePolling(() => listTrustedIps(), [], 30000);
  const [ip, setIp] = useState('');
  const [hours, setHours] = useState(24);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [formError, setFormError] = useState<string | null>(null);

  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    const v = ip.trim();
    if (!IP_PATTERN.test(v)) {
      setFormError('Tek bir IP girin (ör. 203.0.113.7); aralık (CIDR) kısmi güven alamaz');
      return;
    }
    setBusy(true);
    setFormError(null);
    createTrustedIp({ ip: v, durationHours: hours, reason: reason.trim() || undefined })
      .then(() => {
        setIp('');
        setReason('');
        refresh();
      })
      .catch((err) => setFormError(errorMessage(err, 'Güven eklenemedi')))
      .finally(() => setBusy(false));
  };

  const remove = (t: TrustedIp) => {
    if (!window.confirm(`Remove partial trust for ${t.ip}?`)) return;
    setBusyId(t.id);
    setFormError(null);
    deleteTrustedIp(t.id)
      .then(refresh)
      .catch((err) => setFormError(errorMessage(err, 'Güven kaldırılamadı')))
      .finally(() => setBusyId(null));
  };

  return (
    <div className="flex flex-col gap-3 mt-4">
      <div>
        <h3 className="font-headline-sm text-headline-sm text-text-primary">Partial trust</h3>
        <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
          Time-limited trust for a single IP (after a successful login, or added here). Only rules marked SKIP TRUSTED
          ignore it; SQL injection, RCE and virtual patches still ban.
        </p>
      </div>

      <form onSubmit={onSubmit} className="flex flex-col md:flex-row gap-2 md:items-center">
        <input value={ip} onChange={(e) => setIp(e.target.value)} placeholder="203.0.113.7" className={`${fieldClass} font-data-mono md:w-56`} />
        <select value={hours} onChange={(e) => setHours(Number(e.target.value))} className={fieldClass}>
          {durations.map((d) => (
            <option key={d.hours} value={d.hours}>
              {d.label}
            </option>
          ))}
        </select>
        <input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Reason (optional)" maxLength={255} className={`${fieldClass} flex-1`} />
        <button
          type="submit"
          disabled={busy}
          className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-primary transition-colors disabled:opacity-50"
        >
          {busy ? '...' : 'Trust'}
        </button>
      </form>
      {formError && <p className="font-body-sm text-body-sm text-error">{formError}</p>}

      <div className="bg-surface border border-border rounded overflow-x-auto">
        {loading && !items && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
        {error && !items && <div className="p-6 text-error font-body-sm text-body-sm">Failed to load data.</div>}
        {items && items.length === 0 && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">No trusted IPs.</div>}
        {items && items.length > 0 && (
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                <th className="py-3 px-4">IP</th>
                <th className="py-3 px-4">Source</th>
                <th className="py-3 px-4">Reason</th>
                <th className="py-3 px-4">Added by</th>
                <th className="py-3 px-4">Expires</th>
                <th className="py-3 px-4 w-28" />
              </tr>
            </thead>
            <tbody className="divide-y divide-border font-body-sm text-body-sm">
              {items.map((t) => (
                <tr key={t.id} className="hover:bg-hover">
                  <td className="py-2 px-4 font-data-mono text-data-mono text-text-primary">{t.ip}</td>
                  <td className="py-2 px-4 text-on-surface">{t.source === 'LOGIN' ? 'Login' : 'Manual'}</td>
                  <td className="py-2 px-4 text-on-surface truncate max-w-[260px]" title={t.reason ?? ''}>{t.reason ?? '—'}</td>
                  <td className="py-2 px-4 text-on-surface">{t.createdBy}</td>
                  <td className="py-2 px-4 whitespace-nowrap text-warning">{new Date(t.expiresAt).toLocaleString()}</td>
                  <td className="py-2 px-4 text-right">
                    <button
                      onClick={() => remove(t)}
                      disabled={busyId === t.id}
                      className="px-3 py-1 border border-border rounded hover:bg-hover hover:border-error text-text-primary disabled:opacity-50"
                    >
                      {busyId === t.id ? '...' : 'Remove'}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
