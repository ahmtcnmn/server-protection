import { useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { listAgents } from '../api/agents';
import { getInventory } from '../api/inventory';
import { usePolling } from '../hooks/usePolling';
import type { InventoryItem } from '../types';

const inputClass =
  'bg-background border border-border text-on-surface font-body-sm text-body-sm rounded px-2 py-1.5 focus:outline-none focus:border-primary-container focus:ring-1 focus:ring-primary-container h-8';

const PAGE_SIZE = 100;

function itemKey(i: InventoryItem) {
  return `${i.ecosystem}|${i.name}|${i.path ?? ''}|${i.version}`;
}

export function SoftwarePage() {
  // ?agentId=1 ile gelinirse o Agent seçili gelsin
  const [params] = useSearchParams();
  const [agentId, setAgentId] = useState(params.get('agentId') ?? '');
  const [ecosystem, setEcosystem] = useState('');
  const [search, setSearch] = useState('');
  const [exposedOnly, setExposedOnly] = useState(false);
  const [page, setPage] = useState(0);

  const { data: agentsPage } = usePolling(() => listAgents({ page: 0, size: 100, sort: 'hostname,asc' }), [], 0);
  const agents = (agentsPage?.content ?? []).filter((a) => !a.revokedAt);

  // Seçim yoksa ilk aktif Agent
  useEffect(() => {
    const first = agentsPage?.content.find((a) => !a.revokedAt);
    if (!agentId && first) setAgentId(String(first.id));
  }, [agentId, agentsPage]);

  useEffect(() => {
    setPage(0);
  }, [agentId, ecosystem, search, exposedOnly]);

  const { data: inv, loading, error } = usePolling(
    () => (agentId ? getInventory(Number(agentId)) : Promise.resolve(null)),
    [agentId],
    60000,
  );

  const items = inv?.items;
  const ecosystems = useMemo(() => {
    const counts = new Map<string, number>();
    (items ?? []).forEach((i) => counts.set(i.ecosystem, (counts.get(i.ecosystem) ?? 0) + 1));
    return [...counts.entries()].sort((a, b) => b[1] - a[1]);
  }, [items]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (items ?? []).filter(
      (i) =>
        (!ecosystem || i.ecosystem === ecosystem) &&
        (!exposedOnly || i.exposed) &&
        (!q || i.name.toLowerCase().includes(q) || (i.sourceName ?? '').toLowerCase().includes(q) || (i.path ?? '').toLowerCase().includes(q)),
    );
  }, [items, ecosystem, search, exposedOnly]);

  const pageCount = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const shown = filtered.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE);
  const exposedCount = (items ?? []).filter((i) => i.exposed).length;
  const changes = inv?.changes;
  const changeCount = changes ? changes.added.length + changes.removed.length + changes.changed.length : 0;

  return (
    <div className="p-container-padding flex-1 flex flex-col gap-4">
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Software</h2>
          <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
            Software inventory reported by each agent (OS packages, WordPress, lockfiles). Collected hourly; vulnerabilities are matched on the
            Manager.
          </p>
        </div>
        <select value={agentId} onChange={(e) => setAgentId(e.target.value)} className={inputClass}>
          {agents.length === 0 && <option value="">No agents</option>}
          {agents.map((a) => (
            <option key={a.id} value={a.id}>
              {a.hostname}
            </option>
          ))}
        </select>
      </div>

      {loading && !inv && agentId && <div className="text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
      {error && !inv && <div className="text-error font-body-sm text-body-sm">Failed to load data.</div>}

      {inv && inv.snapshotId == null && (
        <div className="bg-surface border border-border rounded p-6 text-on-surface-variant font-body-sm text-body-sm">
          {inv.hostname} has not sent an inventory yet. Agents collect it a few seconds after start, then hourly.
        </div>
      )}

      {inv && inv.snapshotId != null && (
        <>
          <div className="grid grid-cols-2 md:grid-cols-4 gap-element-gap">
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Operating system</p>
              <p className="font-body-md text-body-md text-text-primary">{inv.os ?? '—'}</p>
            </div>
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Software</p>
              <p className="font-headline-md text-headline-md font-bold text-text-primary">{inv.items.length}</p>
            </div>
            <div className="bg-surface border border-border rounded p-4" title="Packages whose processes listen on a public interface">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Network exposed</p>
              <p className="font-headline-md text-headline-md font-bold text-warning">{exposedCount}</p>
            </div>
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Last inventory</p>
              <p className="font-body-sm text-body-sm text-text-primary">{inv.receivedAt ? new Date(inv.receivedAt).toLocaleString() : '—'}</p>
              <p className="font-body-sm text-[11px] text-on-surface-variant">
                {inv.matchedAt ? `matched ${new Date(inv.matchedAt).toLocaleTimeString()}` : 'matching pending'} · {inv.snapshotCount} snapshots
              </p>
            </div>
          </div>

          {changes && (
            <div className="bg-surface border border-border rounded p-4 flex flex-col gap-2 font-body-sm text-body-sm">
              <p className="font-label-caps text-label-caps text-on-surface-variant">
                {changes.previousAt ? `Changes since ${new Date(changes.previousAt).toLocaleString()}` : 'First inventory'}
              </p>
              {changes.previousAt && changeCount === 0 && <p className="text-on-surface-variant">No changes.</p>}
              {changes.changed.map((c) => (
                <p key={`c|${c.ecosystem}|${c.name}|${c.path ?? ''}`} className="text-on-surface">
                  <span className="material-symbols-outlined text-[14px] text-primary align-middle mr-1">upgrade</span>
                  {c.name} <span className="text-on-surface-variant">({c.ecosystem})</span>{' '}
                  <span className="font-data-mono text-data-mono">
                    {c.fromVersion} → {c.toVersion}
                  </span>
                  {c.path && <span className="text-on-surface-variant text-[11px]"> · {c.path}</span>}
                </p>
              ))}
              {changes.added.slice(0, 20).map((i) => (
                <p key={`a|${itemKey(i)}`} className="text-success">
                  + {i.name} {i.version} <span className="text-on-surface-variant">({i.ecosystem})</span>
                </p>
              ))}
              {changes.removed.slice(0, 20).map((i) => (
                <p key={`r|${itemKey(i)}`} className="text-error">
                  − {i.name} {i.version} <span className="text-on-surface-variant">({i.ecosystem})</span>
                </p>
              ))}
              {changes.added.length + changes.removed.length > 40 && (
                <p className="text-on-surface-variant">… and more ({changes.added.length} added, {changes.removed.length} removed)</p>
              )}
            </div>
          )}

          <div className="flex flex-wrap items-center gap-2">
            <select value={ecosystem} onChange={(e) => setEcosystem(e.target.value)} className={inputClass}>
              <option value="">All ecosystems</option>
              {ecosystems.map(([e, n]) => (
                <option key={e} value={e}>
                  {e} ({n})
                </option>
              ))}
            </select>
            <input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Name or path..." className={`${inputClass} w-52`} />
            <label className="flex items-center gap-2 font-body-sm text-body-sm text-on-surface-variant cursor-pointer">
              <input type="checkbox" checked={exposedOnly} onChange={(e) => setExposedOnly(e.target.checked)} />
              Network exposed only
            </label>
            <Link to={`/vulnerabilities?agentId=${inv.agentId}`} className="ml-auto text-primary hover:underline font-body-sm text-body-sm">
              Vulnerabilities of {inv.hostname} →
            </Link>
          </div>

          <div className="bg-surface border border-border rounded overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                  <th className="py-3 px-4">Name</th>
                  <th className="py-3 px-4">Version</th>
                  <th className="py-3 px-4">Ecosystem</th>
                  <th className="py-3 px-4">Path</th>
                  <th className="py-3 px-4 w-24">Exposed</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border font-body-sm text-body-sm">
                {shown.length === 0 && (
                  <tr>
                    <td colSpan={5} className="py-8 px-4 text-center text-on-surface-variant">
                      No software matches the filters.
                    </td>
                  </tr>
                )}
                {shown.map((i, idx) => (
                  <tr key={`${itemKey(i)}|${idx}`} className="hover:bg-hover">
                    <td className="py-2 px-4 text-text-primary">
                      {i.name}
                      {i.sourceName && i.sourceName !== i.name && (
                        <span className="text-on-surface-variant text-[11px]"> (source: {i.sourceName})</span>
                      )}
                    </td>
                    <td className="py-2 px-4 font-data-mono text-data-mono text-on-surface">{i.version}</td>
                    <td className="py-2 px-4 text-on-surface-variant">{i.ecosystem}</td>
                    <td className="py-2 px-4 text-on-surface-variant text-[11px] truncate max-w-[320px]" title={i.path ?? ''}>
                      {i.path ?? '—'}
                    </td>
                    <td className="py-2 px-4">
                      {i.exposed && (
                        <span className="px-2 py-0.5 rounded-sm border font-label-caps text-label-caps bg-warning/15 text-warning border-warning/30">
                          PUBLIC
                        </span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {pageCount > 1 && (
              <div className="flex items-center justify-between p-3 border-t border-border font-body-sm text-body-sm text-on-surface-variant">
                <span>{`Page ${page + 1}/${pageCount} · ${filtered.length} items`}</span>
                <div className="flex gap-2">
                  <button onClick={() => setPage((p) => Math.max(0, p - 1))} disabled={page === 0} className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50">
                    Prev
                  </button>
                  <button
                    onClick={() => setPage((p) => Math.min(pageCount - 1, p + 1))}
                    disabled={page >= pageCount - 1}
                    className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50"
                  >
                    Next
                  </button>
                </div>
              </div>
            )}
          </div>
        </>
      )}
    </div>
  );
}
