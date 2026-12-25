import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { listDecisions } from '../api/decisions';
import { getSimulationSummary } from '../api/simulation';
import { usePolling } from '../hooks/usePolling';

type Tab = 'active' | 'inactive';

const DAY_OPTIONS = [1, 7, 30] as const;

function modeBadge(mode: string | null) {
  const m = mode?.toLowerCase() ?? null;
  const cls =
    m === 'simulate'
      ? 'bg-warning/15 text-warning border-warning/30'
      : m === 'block'
        ? 'bg-error/15 text-error border-error/30'
        : 'bg-surface-variant text-on-surface-variant border-border';
  return <span className={`px-2 py-0.5 rounded-sm border font-label-caps text-label-caps ${cls}`}>{m ?? 'removed'}</span>;
}

/**
 * Simülasyon (Madde 8): simulate modundaki kurallar (ya da global gözlem modunda tüm kurallar) "gerçek olsaydı"
 * kimi banlayacaktı. Bu kararlar Agent'a gitmez, ufw değişmez.
 */
export function SimulationPage() {
  const [days, setDays] = useState<number>(7);
  const [tab, setTab] = useState<Tab>('active');
  const [page, setPage] = useState(0);

  useEffect(() => {
    setPage(0);
  }, [tab]);

  const summary = usePolling(() => getSimulationSummary(days), [days], 10000);
  const decisions = usePolling(
    () => listDecisions({ status: tab, simulated: true, page, size: 20 }),
    [tab, page],
    10000,
  );

  const s = summary.data;
  const totals = (s?.rules ?? []).reduce(
    (acc, r) => ({ alerts: acc.alerts + r.alerts, bans: acc.bans + r.bans, allowlisted: acc.allowlisted + r.allowlisted }),
    { alerts: 0, bans: 0, allowlisted: 0 },
  );
  const list = decisions.data?.content ?? [];

  return (
    <div className="p-container-padding flex-1 flex flex-col gap-4">
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Simulation</h2>
          <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
            Rules in <span className="font-data-mono">simulate</span> mode run on live traffic and record who they would have
            banned. These decisions are never sent to agents; the firewall does not change.
          </p>
        </div>
        <div className="flex items-center gap-2 font-body-sm text-body-sm">
          <span className="text-on-surface-variant">Last</span>
          {DAY_OPTIONS.map((d) => (
            <button
              key={d}
              onClick={() => setDays(d)}
              className={`px-3 py-1 border rounded ${
                days === d ? 'border-primary text-primary' : 'border-border text-on-surface-variant hover:text-text-primary'
              }`}
            >
              {d === 1 ? '24h' : `${d}d`}
            </button>
          ))}
        </div>
      </div>

      {s?.globalSimulation && (
        <div className="border border-warning/40 bg-warning/10 rounded p-3 font-body-sm text-body-sm text-warning flex items-center gap-2">
          <span className="material-symbols-outlined text-[18px]">science</span>
          Global observation mode is on (security.simulation-global): every rule only simulates. No automatic bans are
          enforced; manual blocks still apply.
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        {[
          ['Threshold hits', totals.alerts, 'text-text-primary'],
          ['Would-be bans', totals.bans, 'text-warning'],
          ['Skipped by allowlist', totals.allowlisted, 'text-on-surface-variant'],
        ].map(([label, value, cls]) => (
          <div key={label as string} className="bg-surface border border-border rounded p-4">
            <div className="font-label-caps text-label-caps text-on-surface-variant">{label}</div>
            <div className={`font-headline-lg text-headline-lg ${cls}`}>{value as number}</div>
          </div>
        ))}
      </div>

      <div className="bg-surface border border-border rounded overflow-x-auto">
        {summary.loading && !s && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
        {summary.error && !s && <div className="p-6 text-error font-body-sm text-body-sm">Failed to load data.</div>}
        {s && (
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                <th className="py-3 px-4">Rule</th>
                <th className="py-3 px-4">Mode now</th>
                <th className="py-3 px-4 text-right">Threshold hits</th>
                <th className="py-3 px-4 text-right">Would-be bans</th>
                <th className="py-3 px-4 text-right">Distinct IPs</th>
                <th className="py-3 px-4 text-right">Allowlisted</th>
                <th className="py-3 px-4">Last</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border font-body-sm text-body-sm">
              {s.rules.length === 0 && (
                <tr>
                  <td colSpan={7} className="py-8 px-4 text-center text-on-surface-variant">
                    No rule is in simulate mode. Set <span className="font-data-mono">action.mode: simulate</span> on a rule
                    to try it on live traffic.
                  </td>
                </tr>
              )}
              {s.rules.map((r) => (
                <tr key={r.rule} className="hover:bg-hover">
                  <td className="py-2 px-4 font-data-mono text-data-mono text-text-primary">
                    <Link to="/rules" className="hover:text-primary">
                      {r.rule}
                    </Link>
                  </td>
                  <td className="py-2 px-4">{modeBadge(r.mode)}</td>
                  <td className="py-2 px-4 text-right">{r.alerts}</td>
                  <td className="py-2 px-4 text-right text-warning">{r.bans}</td>
                  <td className="py-2 px-4 text-right">{r.ips}</td>
                  <td className="py-2 px-4 text-right text-on-surface-variant">{r.allowlisted}</td>
                  <td className="py-2 px-4 text-on-surface-variant whitespace-nowrap">
                    {r.lastAt ? new Date(r.lastAt).toLocaleString() : '—'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="flex items-center gap-8 border-b border-border">
        {(['active', 'inactive'] as const).map((t) => (
          <button
            key={t}
            onClick={() => setTab(t)}
            className={`pb-3 border-b-2 font-body-md text-body-md transition-colors ${
              tab === t ? 'border-primary text-primary font-semibold' : 'border-transparent text-on-surface-variant hover:text-text-primary'
            }`}
          >
            {t === 'active' ? 'Simulated bans (active)' : 'History'}
          </button>
        ))}
      </div>

      <div className="bg-surface border border-border rounded overflow-x-auto">
        {decisions.loading && !decisions.data && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
        {decisions.error && !decisions.data && <div className="p-6 text-error font-body-sm text-body-sm">Failed to load data.</div>}
        {decisions.data && (
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                <th className="py-3 px-4">IP</th>
                <th className="py-3 px-4">Rule</th>
                <th className="py-3 px-4">Events</th>
                <th className="py-3 px-4">Created</th>
                <th className="py-3 px-4">Would expire</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border font-body-sm text-body-sm">
              {list.length === 0 && (
                <tr>
                  <td colSpan={5} className="py-8 px-4 text-center text-on-surface-variant">
                    {tab === 'active' ? 'No active simulated bans.' : 'No past simulated bans.'}
                  </td>
                </tr>
              )}
              {list.map((d) => (
                <tr key={d.id} className="hover:bg-hover">
                  <td className="py-2 px-4">
                    <Link
                      to={`/events?search=${encodeURIComponent(d.value)}`}
                      className="font-data-mono text-data-mono text-text-primary hover:text-primary"
                    >
                      {d.value}
                    </Link>
                    <div className="text-on-surface-variant text-[11px]">#{d.id} · simulated</div>
                  </td>
                  <td className="py-2 px-4 font-data-mono text-data-mono text-on-surface">{d.scenario?.replace(/^rule:/, '') ?? '—'}</td>
                  <td className="py-2 px-4 text-on-surface-variant">
                    {d.alertEventsCount != null ? `${d.alertEventsCount} on ${d.alertAgentHostname ?? '?'}` : '—'}
                  </td>
                  <td className="py-2 px-4 text-on-surface-variant whitespace-nowrap">{new Date(d.createdAt).toLocaleString()}</td>
                  <td className="py-2 px-4 text-on-surface-variant whitespace-nowrap">{new Date(d.expiresAt).toLocaleString()}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {decisions.data && decisions.data.totalPages > 1 && (
          <div className="flex items-center justify-between p-3 border-t border-border font-body-sm text-body-sm text-on-surface-variant">
            <span>{`Page ${decisions.data.number + 1}/${decisions.data.totalPages} · ${decisions.data.totalElements} total`}</span>
            <div className="flex gap-2">
              <button
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                disabled={decisions.data.first}
                className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50"
              >
                Prev
              </button>
              <button
                onClick={() => setPage((p) => p + 1)}
                disabled={decisions.data.last}
                className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50"
              >
                Next
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
