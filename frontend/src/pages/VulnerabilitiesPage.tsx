import { useEffect, useState, type ReactNode } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { listAgents } from '../api/agents';
import { errorMessage } from '../api/client';
import {
  downloadFindingsCsv,
  getVulnerabilitySummary,
  listFindings,
  setFindingStatus,
  startVulnerabilitySync,
} from '../api/vulnerabilities';
import { requestVirtualPatch } from '../api/virtualPatches';
import { usePolling } from '../hooks/usePolling';
import type { Finding, FindingPriority, FindingStatus } from '../types';

const inputClass =
  'bg-background border border-border text-on-surface font-body-sm text-body-sm rounded px-2 py-1.5 focus:outline-none focus:border-primary-container focus:ring-1 focus:ring-primary-container h-8';

// Sekme → API status filtresi ('' = hepsi)
const tabs: { key: FindingStatus | ''; label: string }[] = [
  { key: 'OPEN', label: 'Open' },
  { key: 'VIRTUALLY_PATCHED', label: 'Virtually patched' },
  { key: 'ACCEPTED_RISK', label: 'Accepted risk' },
  { key: 'FIXED', label: 'Fixed' },
  { key: '', label: 'All' },
];

const priorityClasses: Record<FindingPriority, string> = {
  P1: 'bg-error/15 text-error border-error/30',
  P2: 'bg-high-severity/15 text-high-severity border-high-severity/30',
  P3: 'bg-warning/15 text-warning border-warning/30',
};

const priorityHint: Record<FindingPriority, string> = {
  P1: 'Actively exploited (CISA KEV) or EPSS ≥ 0.5',
  P2: 'CVSS ≥ 7.0',
  P3: 'Other',
};

const statusClasses: Record<FindingStatus, string> = {
  OPEN: 'bg-error/15 text-error border-error/30',
  VIRTUALLY_PATCHED: 'bg-primary/15 text-primary border-primary/30',
  ACCEPTED_RISK: 'bg-warning/15 text-warning border-warning/30',
  FIXED: 'bg-success/15 text-success border-success/30',
};

/** Referanslar dış kaynaklardan (OSV, Wordfence) gelir: yalnız http(s) bağlantı olur, gerisi (javascript: vb.) düz metin. */
function safeHttpUrl(u: string): string | null {
  try {
    const p = new URL(u);
    return p.protocol === 'https:' || p.protocol === 'http:' ? p.href : null;
  } catch {
    return null;
  }
}

/** Listede gösterilecek kimlik: varsa CVE, yoksa kaynağın kimliği. */
function displayId(f: Finding) {
  return f.aliases.find((a) => a.startsWith('CVE-')) ?? f.vulnerabilityId;
}

function Badge({ text, classes, title }: { text: string; classes: string; title?: string }) {
  return (
    <span title={title} className={`px-2 py-0.5 rounded-sm border font-label-caps text-label-caps whitespace-nowrap ${classes}`}>
      {text}
    </span>
  );
}

function Stat({ label, value, accent, icon }: { label: string; value: number | string; accent: string; icon: string }) {
  return (
    <div className="bg-surface border border-border rounded p-4 relative overflow-hidden">
      <div className={`absolute inset-0 border-l-2 ${accent}`} />
      <div className="relative z-10 flex justify-between items-start">
        <div>
          <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">{label}</p>
          <p className="font-headline-md text-headline-md font-bold text-text-primary">{value}</p>
        </div>
        <span className="material-symbols-outlined text-on-surface-variant">{icon}</span>
      </div>
    </div>
  );
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">{label}</p>
      <div className="font-body-sm text-body-sm text-on-surface break-words">{children}</div>
    </div>
  );
}

export function VulnerabilitiesPage() {
  // ?agentId=1 ile gelinirse (ör. agent detayından) filtre hazır gelsin
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [status, setStatus] = useState<FindingStatus | ''>('OPEN');
  const [priority, setPriority] = useState<FindingPriority | ''>('');
  const [agentId, setAgentId] = useState(params.get('agentId') ?? '');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<Finding | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    setPage(0);
  }, [status, priority, agentId, search]);

  const { data: agentsPage } = usePolling(() => listAgents({ page: 0, size: 100, sort: 'hostname,asc' }), [], 0);
  const { data: summary, refresh: refreshSummary } = usePolling(getVulnerabilitySummary, [], 15000);
  const { data: pageData, loading, error, refresh } = usePolling(
    () =>
      listFindings({
        status: status || undefined,
        priority: priority || undefined,
        agentId: agentId ? Number(agentId) : undefined,
        q: search.trim() || undefined,
        page,
        size: 25,
      }),
    [status, priority, agentId, search, page],
    15000,
  );

  const findings = pageData?.content ?? [];

  // Liste yenilenince açık detay da güncel kalsın (durum değişmiş olabilir)
  useEffect(() => {
    if (!selected || !pageData) return;
    const fresh = pageData.content.find((f) => f.id === selected.id);
    if (fresh && fresh !== selected) setSelected(fresh);
  }, [pageData, selected]);

  const sync = () => {
    setBusy(true);
    setActionError(null);
    startVulnerabilitySync()
      .then(() => setNotice('Sync started. Sources are refreshed and inventories re-matched in the background (a few minutes).'))
      .catch((err) => setActionError(errorMessage(err, 'Senkron başlatılamadı')))
      .finally(() => setBusy(false));
  };

  const exportCsv = () => {
    setActionError(null);
    downloadFindingsCsv({ status: status || undefined, agentId: agentId ? Number(agentId) : undefined }).catch((err) =>
      setActionError(errorMessage(err, 'CSV indirilemedi')),
    );
  };

  const changeStatus = (f: Finding, next: 'OPEN' | 'ACCEPTED_RISK') => {
    const question =
      next === 'ACCEPTED_RISK'
        ? `Accept the risk for ${displayId(f)} on ${f.hostname}? It stays recorded but leaves the open list.`
        : `Reopen ${displayId(f)} on ${f.hostname}?`;
    if (!window.confirm(question)) return;
    setBusy(true);
    setActionError(null);
    setFindingStatus(f.id, next)
      .then((updated) => {
        setSelected(updated);
        refresh();
        refreshSummary();
      })
      .catch((err) => setActionError(errorMessage(err, 'Durum değiştirilemedi')))
      .finally(() => setBusy(false));
  };

  // Sanal yama süreci başlatır ve Sanal yamalar sayfasında açar (aynı açıkta açık süreç varsa Manager hatası görünür)
  const startPatch = (f: Finding) => {
    if (!window.confirm(`Start a virtual patch for ${displayId(f)}? A request package will be prepared for a temporary detection rule.`)) return;
    setBusy(true);
    setActionError(null);
    requestVirtualPatch(f.vulnerabilityId)
      .then((p) => navigate(`/virtual-patches?id=${p.id}`))
      .catch((err) => setActionError(errorMessage(err, 'Sanal yama talebi açılamadı')))
      .finally(() => setBusy(false));
  };

  const copyCommand = (cmd: string) => {
    navigator.clipboard.writeText(cmd).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  };

  const sources = summary ? Object.entries(summary.sources) : [];

  return (
    <div className="flex-1 flex flex-col relative overflow-hidden">
      <div className="p-container-padding flex flex-col gap-4 overflow-auto">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div>
            <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Vulnerabilities</h2>
            <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
              Agent inventories matched against OSV and Wordfence. Priority uses CISA KEV and EPSS, not CVSS alone.
            </p>
          </div>
          <div className="flex items-center gap-3">
            <button
              onClick={exportCsv}
              className="border border-border text-text-primary font-body-sm px-3 py-1.5 rounded hover:bg-hover flex items-center gap-1"
            >
              <span className="material-symbols-outlined text-[18px]">download</span>
              CSV
            </button>
            <button
              onClick={sync}
              disabled={busy}
              className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-primary transition-colors flex items-center gap-1 disabled:opacity-50"
            >
              <span className="material-symbols-outlined text-[18px]">sync</span>
              Sync now
            </button>
          </div>
        </div>

        {summary && (
          <>
            <div className="grid grid-cols-2 md:grid-cols-3 xl:grid-cols-6 gap-element-gap">
              <Stat label="Open P1" value={summary.openByPriority.P1 ?? 0} accent="border-error bg-error/5" icon="local_fire_department" />
              <Stat label="Open P2" value={summary.openByPriority.P2 ?? 0} accent="border-high-severity bg-high-severity/5" icon="priority_high" />
              <Stat label="Open P3" value={summary.openByPriority.P3 ?? 0} accent="border-warning bg-warning/5" icon="info" />
              <Stat label="Virtually patched" value={summary.virtuallyPatched} accent="border-primary bg-primary/5" icon="shield" />
              <Stat label="Accepted risk" value={summary.acceptedRisk} accent="border-border" icon="gavel" />
              <Stat label="Fixed" value={summary.fixed} accent="border-success bg-success/5" icon="task_alt" />
            </div>
            <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-body-sm text-body-sm text-on-surface-variant">
              <span>Last sync: {summary.lastSyncAt ? new Date(summary.lastSyncAt).toLocaleString() : 'not yet (runs every 6 h)'}</span>
              {sources.map(([name, enabled]) => (
                <span key={name} className="flex items-center gap-1" title={enabled ? 'Enabled' : 'Disabled (no API key)'}>
                  <span className={`w-1.5 h-1.5 rounded-full ${enabled ? 'bg-success' : 'bg-on-surface-variant'}`} />
                  {name}
                </span>
              ))}
              {summary.lastSyncError && <span className="text-error">Last error: {summary.lastSyncError}</span>}
            </div>
          </>
        )}

        {notice && <p className="font-body-sm text-body-sm text-primary">{notice}</p>}
        {actionError && <p className="font-body-sm text-body-sm text-error">{actionError}</p>}

        <div className="flex flex-col md:flex-row md:items-end justify-between gap-3 border-b border-border">
          <div className="flex items-center gap-6 overflow-x-auto">
            {tabs.map((t) => (
              <button
                key={t.label}
                onClick={() => setStatus(t.key)}
                className={`pb-3 border-b-2 font-body-md text-body-md whitespace-nowrap transition-colors ${
                  status === t.key ? 'border-primary text-primary font-semibold' : 'border-transparent text-on-surface-variant hover:text-text-primary'
                }`}
              >
                {t.label}
              </button>
            ))}
          </div>
          <div className="flex items-center gap-2 pb-2">
            <select value={priority} onChange={(e) => setPriority(e.target.value as FindingPriority | '')} className={inputClass}>
              <option value="">All priorities</option>
              <option value="P1">P1</option>
              <option value="P2">P2</option>
              <option value="P3">P3</option>
            </select>
            <select value={agentId} onChange={(e) => setAgentId(e.target.value)} className={inputClass}>
              <option value="">All agents</option>
              {agentsPage?.content.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.hostname}
                </option>
              ))}
            </select>
            <input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Package or CVE..."
              className={`${inputClass} w-44`}
            />
          </div>
        </div>

        <div className="bg-surface border border-border rounded overflow-x-auto">
          {loading && !pageData && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
          {error && !pageData && <div className="p-6 text-error font-body-sm text-body-sm">Failed to load data.</div>}
          {pageData && (
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                  <th className="py-3 px-4 w-16">Priority</th>
                  <th className="py-3 px-4">Vulnerability</th>
                  <th className="py-3 px-4">Package</th>
                  <th className="py-3 px-4">Installed → Fixed</th>
                  <th className="py-3 px-4">Risk</th>
                  <th className="py-3 px-4">Agent</th>
                  {status === '' && <th className="py-3 px-4">Status</th>}
                </tr>
              </thead>
              <tbody className="divide-y divide-border font-body-sm text-body-sm">
                {findings.length === 0 && (
                  <tr>
                    <td colSpan={7} className="py-8 px-4 text-center text-on-surface-variant">
                      No findings match the filters.
                    </td>
                  </tr>
                )}
                {findings.map((f) => (
                  <tr
                    key={f.id}
                    onClick={() => setSelected(f)}
                    className={`hover:bg-hover cursor-pointer ${selected?.id === f.id ? 'bg-hover' : ''}`}
                  >
                    <td className="py-2 px-4">
                      <Badge text={f.priority} classes={priorityClasses[f.priority]} title={priorityHint[f.priority]} />
                    </td>
                    <td className="py-2 px-4">
                      <div className="font-data-mono text-data-mono text-text-primary whitespace-nowrap">{displayId(f)}</div>
                      <div className="text-on-surface-variant text-[11px] truncate max-w-[340px]" title={f.summary ?? ''}>
                        {f.summary}
                      </div>
                    </td>
                    <td className="py-2 px-4">
                      <div className="text-on-surface">{f.packageName}</div>
                      <div className="text-on-surface-variant text-[11px]">{f.ecosystem}</div>
                    </td>
                    <td className="py-2 px-4 font-data-mono text-data-mono whitespace-nowrap">
                      <span className="text-on-surface">{f.installedVersion}</span>
                      <span className="text-on-surface-variant"> → </span>
                      <span className={f.fixedVersion ? 'text-success' : 'text-on-surface-variant'}>{f.fixedVersion ?? 'no fix'}</span>
                    </td>
                    <td className="py-2 px-4 whitespace-nowrap">
                      <div className="flex items-center gap-2">
                        {f.kev && <Badge text="KEV" classes="bg-error/15 text-error border-error/30" title="CISA Known Exploited Vulnerabilities" />}
                        <span className="text-on-surface" title="CVSS base score">{f.cvss != null ? f.cvss.toFixed(1) : '—'}</span>
                        {f.epss != null && (
                          <span className="text-on-surface-variant text-[11px]" title="EPSS: probability of exploitation in 30 days">
                            EPSS {(f.epss * 100).toFixed(0)}%
                          </span>
                        )}
                      </div>
                    </td>
                    <td className="py-2 px-4">
                      <Link to={`/agents/${f.agentId}`} onClick={(e) => e.stopPropagation()} className="text-primary hover:underline">
                        {f.hostname}
                      </Link>
                    </td>
                    {status === '' && (
                      <td className="py-2 px-4">
                        <Badge text={f.status.replace('_', ' ')} classes={statusClasses[f.status]} />
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {pageData && pageData.totalPages > 1 && (
            <div className="flex items-center justify-between p-3 border-t border-border font-body-sm text-body-sm text-on-surface-variant">
              <span>{`Page ${pageData.number + 1}/${pageData.totalPages} · ${pageData.totalElements} total`}</span>
              <div className="flex gap-2">
                <button onClick={() => setPage((p) => Math.max(0, p - 1))} disabled={pageData.first} className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50">
                  Prev
                </button>
                <button onClick={() => setPage((p) => p + 1)} disabled={pageData.last} className="px-2 py-1 border border-border rounded hover:bg-hover disabled:opacity-50">
                  Next
                </button>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Bulgu detayı */}
      <div
        className={`absolute top-0 right-0 h-full w-full sm:w-[80%] md:w-[44%] bg-surface border-l border-border shadow-[-10px_0_30px_rgba(0,0,0,0.5)] transform transition-transform duration-300 ease-in-out z-20 flex flex-col ${
          selected ? 'translate-x-0' : 'translate-x-full'
        }`}
      >
        {selected && (
          <>
            <div className="flex items-center justify-between p-4 border-b border-border gap-3">
              <div className="flex items-center gap-3 min-w-0">
                <Badge text={selected.priority} classes={priorityClasses[selected.priority]} title={priorityHint[selected.priority]} />
                <h3 className="font-headline-sm text-headline-sm font-bold text-text-primary truncate">{displayId(selected)}</h3>
                <Badge text={selected.status.replace('_', ' ')} classes={statusClasses[selected.status]} />
              </div>
              <button className="text-on-surface-variant hover:text-text-primary" onClick={() => setSelected(null)}>
                <span className="material-symbols-outlined">close</span>
              </button>
            </div>
            <div className="flex-1 overflow-auto p-4 flex flex-col gap-6">
              <p className="font-body-md text-body-md text-text-primary">{selected.summary}</p>
              {actionError && <p className="font-body-sm text-body-sm text-error">{actionError}</p>}

              <div className="grid grid-cols-2 gap-4">
                <Field label="Package">
                  {selected.packageName} <span className="text-on-surface-variant">({selected.ecosystem})</span>
                </Field>
                <Field label="Agent">
                  <Link to={`/agents/${selected.agentId}`} className="text-primary hover:underline">
                    {selected.hostname}
                  </Link>
                </Field>
                <Field label="Installed → Fixed">
                  <span className="font-data-mono text-data-mono">
                    {selected.installedVersion} → {selected.fixedVersion ?? 'no fix yet'}
                  </span>
                </Field>
                <Field label="Priority reason">{priorityHint[selected.priority]}</Field>
                <Field label="CVSS">
                  {selected.cvss != null ? selected.cvss.toFixed(1) : '—'}
                  {selected.severityLabel ? ` (${selected.severityLabel})` : ''}
                </Field>
                <Field label="EPSS / KEV">
                  {selected.epss != null ? `${(selected.epss * 100).toFixed(1)}%` : '—'} · {selected.kev ? 'in CISA KEV' : 'not in KEV'}
                </Field>
                {selected.path && <Field label="Path">{selected.path}</Field>}
                {selected.binaries.length > 0 && <Field label="Binary packages">{selected.binaries.join(', ')}</Field>}
                <Field label="Source / ID">
                  {selected.source} · <span className="font-data-mono text-data-mono text-[11px]">{selected.vulnerabilityId}</span>
                </Field>
                <Field label="Network exposure">{selected.exposed ? 'Listening on a public interface' : 'Not detected'}</Field>
                <Field label="First seen">{new Date(selected.firstSeen).toLocaleString()}</Field>
                <Field label={selected.closedAt ? 'Closed' : 'Last seen'}>
                  {new Date(selected.closedAt ?? selected.lastSeen).toLocaleString()}
                </Field>
              </div>

              {selected.recommendedCommand && (
                <div className="flex flex-col gap-2">
                  <div className="flex justify-between items-end">
                    <p className="font-label-caps text-label-caps text-on-surface-variant">Recommended fix</p>
                    <button
                      onClick={() => copyCommand(selected.recommendedCommand!)}
                      className="text-primary font-body-sm text-[11px] hover:underline flex items-center gap-1"
                    >
                      <span className="material-symbols-outlined text-[14px]">{copied ? 'check' : 'content_copy'}</span>
                      {copied ? 'Copied' : 'Copy'}
                    </button>
                  </div>
                  <pre className="bg-background border border-border rounded p-3 font-data-mono text-data-mono text-text-primary whitespace-pre-wrap break-all">
                    {selected.recommendedCommand}
                  </pre>
                </div>
              )}

              {selected.references.length > 0 && (
                <div className="flex flex-col gap-1">
                  <p className="font-label-caps text-label-caps text-on-surface-variant">References</p>
                  {selected.references.slice(0, 10).map((r) => {
                    const href = safeHttpUrl(r);
                    return href ? (
                      <a key={r} href={href} target="_blank" rel="noreferrer noopener" className="text-primary hover:underline font-body-sm text-body-sm break-all">
                        {r}
                      </a>
                    ) : (
                      <span key={r} className="text-on-surface-variant font-body-sm text-body-sm break-all">
                        {r}
                      </span>
                    );
                  })}
                </div>
              )}

              {(selected.status === 'OPEN' || selected.status === 'ACCEPTED_RISK') && (
                <div className="flex gap-2 pt-2 border-t border-border">
                  {selected.status === 'OPEN' && (
                    <button
                      onClick={() => startPatch(selected)}
                      disabled={busy}
                      className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-3 py-1.5 rounded hover:bg-primary disabled:opacity-50 flex items-center gap-1"
                    >
                      <span className="material-symbols-outlined text-[16px]">shield</span>
                      Request virtual patch
                    </button>
                  )}
                  {selected.status === 'OPEN' ? (
                    <button
                      onClick={() => changeStatus(selected, 'ACCEPTED_RISK')}
                      disabled={busy}
                      className="px-3 py-1.5 border border-border rounded hover:bg-hover hover:border-warning text-text-primary font-body-sm disabled:opacity-50"
                    >
                      Accept risk
                    </button>
                  ) : (
                    <button
                      onClick={() => changeStatus(selected, 'OPEN')}
                      disabled={busy}
                      className="px-3 py-1.5 border border-border rounded hover:bg-hover hover:border-primary text-text-primary font-body-sm disabled:opacity-50"
                    >
                      Reopen
                    </button>
                  )}
                </div>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
