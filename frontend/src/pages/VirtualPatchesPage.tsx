import { useEffect, useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import { errorMessage } from '../api/client';
import {
  approveVirtualPatch,
  enforceVirtualPatch,
  generateDraft,
  getRequestPackage,
  getVirtualPatchCapabilities,
  listVirtualPatches,
  rejectVirtualPatch,
  retireVirtualPatch,
  submitDraft,
} from '../api/virtualPatches';
import { usePolling } from '../hooks/usePolling';
import type { GateReport, VirtualPatch, VirtualPatchStatus } from '../types';

const statusClasses: Record<VirtualPatchStatus, string> = {
  REQUESTED: 'bg-surface-variant text-on-surface-variant border-border',
  DRAFT: 'bg-warning/15 text-warning border-warning/30',
  TESTED: 'bg-primary/15 text-primary border-primary/30',
  APPROVED: 'bg-primary/15 text-primary border-primary/30',
  MONITOR: 'bg-info/15 text-info border-info/30',
  ENFORCE: 'bg-success/15 text-success border-success/30',
  RETIRED: 'bg-surface-variant text-on-surface-variant border-border',
  REJECTED: 'bg-error/15 text-error border-error/30',
};

const statusHint: Record<VirtualPatchStatus, string> = {
  REQUESTED: 'Waiting for a draft rule',
  DRAFT: 'Draft failed the test gate; fix and resubmit',
  TESTED: 'Passed the test gate; waiting for admin approval',
  APPROVED: 'Approved; being deployed',
  MONITOR: 'Deployed in monitor mode: events only, no bans',
  ENFORCE: 'Blocking: matching requests ban the source IP',
  RETIRED: 'Removed (fixed version seen in inventory, or retired manually)',
  REJECTED: 'Rejected',
};

const editable: VirtualPatchStatus[] = ['REQUESTED', 'DRAFT', 'TESTED'];
const closed: VirtualPatchStatus[] = ['RETIRED', 'REJECTED'];

const textareaClass =
  'w-full bg-background border border-border rounded p-2 font-data-mono text-[12px] leading-relaxed text-text-primary focus:outline-none focus:border-primary-container min-h-[180px]';

function formatDuration(seconds: number | null) {
  if (seconds == null) return '—';
  const d = Math.floor(seconds / 86400);
  const h = Math.floor((seconds % 86400) / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  const s = seconds % 60;
  if (d > 0) return `${d}d ${h}h`;
  if (h > 0) return `${h}h ${m}m`;
  if (m > 0) return `${m}m ${s}s`;
  return `${s}s`;
}

function between(from: string | null, to: string | null) {
  if (!from || !to) return null;
  return Math.round((new Date(to).getTime() - new Date(from).getTime()) / 1000);
}

function parseReport(p: VirtualPatch): GateReport | null {
  if (!p.testReport) return null;
  try {
    return JSON.parse(p.testReport) as GateReport;
  } catch {
    return null;
  }
}

function Badge({ status }: { status: VirtualPatchStatus }) {
  return (
    <span title={statusHint[status]} className={`px-2 py-0.5 rounded-sm border font-label-caps text-label-caps whitespace-nowrap ${statusClasses[status]}`}>
      {status}
    </span>
  );
}

function Section({ title, children, right }: { title: string; children: ReactNode; right?: ReactNode }) {
  return (
    <div className="flex flex-col gap-2">
      <div className="flex justify-between items-end">
        <p className="font-label-caps text-label-caps text-on-surface-variant">{title}</p>
        {right}
      </div>
      {children}
    </div>
  );
}

/** Zaman çizelgesi: dolu adımlar ve bir öncekine göre süre. */
function Timeline({ p }: { p: VirtualPatch }) {
  const steps: [string, string | null][] = [
    ['Announced', p.announcedAt],
    ['Requested', p.requestedAt],
    ['Drafted', p.draftedAt],
    ['Tested', p.testedAt],
    ['Approved', p.approvedAt],
    ['Deployed (monitor)', p.deployedAt],
    ['Enforced', p.enforcedAt],
    [p.status === 'REJECTED' ? 'Rejected' : 'Retired', p.retiredAt],
  ];
  const done = steps.filter(([, t]) => t);
  return (
    <ol className="flex flex-col gap-1 font-body-sm text-body-sm">
      {done.map(([label, t], i) => {
        const prev = i > 0 ? done[i - 1][1] : null;
        // Duyuru ile talep arası yıllar olabilir; anlamlı olan talepten sonrası
        const delta = i > 1 ? between(prev, t) : null;
        return (
          <li key={label} className="flex items-center gap-3">
            <span className="w-2 h-2 rounded-full bg-primary shrink-0" />
            <span className="w-40 text-on-surface">{label}</span>
            <span className="text-on-surface-variant">{new Date(t!).toLocaleString()}</span>
            {delta != null && <span className="text-on-surface-variant text-[11px]">+{formatDuration(delta)}</span>}
          </li>
        );
      })}
    </ol>
  );
}

function ReportView({ report }: { report: GateReport }) {
  const cases = report.tests?.cases ?? [];
  const passedCases = cases.filter((c) => c.passed).length;
  return (
    <div className="flex flex-col gap-2 font-body-sm text-body-sm">
      <div className="flex flex-wrap gap-x-4 gap-y-1">
        <span className={report.passed ? 'text-success font-semibold' : 'text-error font-semibold'}>
          {report.passed ? 'Gate passed' : 'Gate failed'}
        </span>
        <span className="text-on-surface-variant">Schema/ReDoS: {report.schema?.ok ? 'ok' : report.schema?.error ?? '—'}</span>
        <span className="text-on-surface-variant">
          Tests: {passedCases}/{cases.length}
        </span>
        <span className="text-on-surface-variant">
          Replay:{' '}
          {report.replay?.skipped
            ? 'skipped'
            : report.replay
              ? `${report.replay.hits ?? 0} hits in ${report.replay.lines ?? 0} lines`
              : '—'}
        </span>
      </div>
      {report.tests?.error && <p className="text-error">{report.tests.error}</p>}
      {report.replay?.skipped && <p className="text-on-surface-variant text-[11px]">Replay: {report.replay.skipped}</p>}
      {(report.replay?.samples?.length ?? 0) > 0 && (
        <pre className="bg-background border border-border rounded p-2 font-data-mono text-[11px] text-warning whitespace-pre-wrap break-all">
          {report.replay!.samples!.join('\n')}
        </pre>
      )}
      {(report.warnings?.length ?? 0) > 0 && (
        <ul className="list-disc pl-5 text-warning">
          {report.warnings!.map((w) => (
            <li key={w}>{w}</li>
          ))}
        </ul>
      )}
      {cases.length > 0 && (
        <table className="w-full text-left border-collapse">
          <tbody className="divide-y divide-border">
            {cases.map((c, i) => (
              <tr key={i}>
                <td className="py-1 pr-2 w-6">
                  <span className={`material-symbols-outlined text-[16px] ${c.passed ? 'text-success' : 'text-error'}`}>
                    {c.passed ? 'check_circle' : 'cancel'}
                  </span>
                </td>
                <td className="py-1 pr-2 text-on-surface-variant text-[11px] w-28">{c.kind}</td>
                <td className="py-1 text-on-surface">
                  {c.name}
                  {c.message && <div className="text-error text-[11px] break-all">{c.message}</div>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}

export function VirtualPatchesPage() {
  // ?id=5 ile gelinirse (ör. Zafiyetler sayfasından talep açınca) detay açık gelsin
  const [params] = useSearchParams();
  const [selectedId, setSelectedId] = useState<number | null>(params.get('id') ? Number(params.get('id')) : null);
  const [showClosed, setShowClosed] = useState(false);
  const [yaml, setYaml] = useState('');
  const [testsYaml, setTestsYaml] = useState('');
  const [createdBy, setCreatedBy] = useState<'MANUAL' | 'AI_MANUAL'>('AI_MANUAL');
  const [pkg, setPkg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  const { data: caps } = usePolling(getVirtualPatchCapabilities, [], 0);
  const { data: patches, loading, error, refresh } = usePolling(listVirtualPatches, [], 10000);

  const visible = (patches ?? []).filter((p) => showClosed || !closed.includes(p.status));
  const selected = (patches ?? []).find((p) => p.id === selectedId) ?? null;
  const report = selected ? parseReport(selected) : null;

  // Başka bir yamaya geçince düzenleyici o yamanın taslağıyla dolsun
  useEffect(() => {
    setPkg(null);
    setActionError(null);
    setCopied(false);
    if (!selectedId) return;
    const p = (patches ?? []).find((x) => x.id === selectedId);
    setYaml(p?.yaml ?? '');
    setTestsYaml(p?.testsYaml ?? '');
    // yalnız seçim değişince; arka plan yenilemesi yazılanı silmesin
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [selectedId, patches === null]);

  const run = (action: () => Promise<VirtualPatch>, fallback: string) => {
    setBusy(true);
    setActionError(null);
    action()
      .then(() => refresh())
      .catch((err) => setActionError(errorMessage(err, fallback)))
      .finally(() => setBusy(false));
  };

  const loadPackage = (p: VirtualPatch) => {
    setActionError(null);
    getRequestPackage(p.id)
      .then(setPkg)
      .catch((err) => setActionError(errorMessage(err, 'Talep paketi alınamadı')));
  };

  const copyPackage = () => {
    if (!pkg) return;
    navigator.clipboard.writeText(pkg).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  };

  const confirmRun = (question: string, action: () => Promise<VirtualPatch>, fallback: string) => {
    if (window.confirm(question)) run(action, fallback);
  };

  const reject = (p: VirtualPatch) => {
    const reason = window.prompt(`Reject ${p.ruleName}? Reason (optional):`, '');
    if (reason === null) return;
    run(() => rejectVirtualPatch(p.id, reason.slice(0, 512)), 'Reddedilemedi');
  };

  return (
    <div className="flex-1 flex flex-col relative overflow-hidden">
      <div className="p-container-padding flex flex-col gap-4 overflow-auto">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div>
            <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Virtual Patches</h2>
            <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
              Temporary detection rules for known vulnerabilities until the software is updated. Start one from a finding on the
              Vulnerabilities page.
            </p>
          </div>
          <label className="flex items-center gap-2 font-body-sm text-body-sm text-on-surface-variant cursor-pointer">
            <input type="checkbox" checked={showClosed} onChange={(e) => setShowClosed(e.target.checked)} />
            Show retired / rejected
          </label>
        </div>

        <div className="bg-surface border border-border rounded overflow-x-auto">
          {loading && !patches && <div className="p-6 text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
          {error && !patches && <div className="p-6 text-error font-body-sm text-body-sm">Failed to load data.</div>}
          {patches && (
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                  <th className="py-3 px-4">Rule</th>
                  <th className="py-3 px-4">Vulnerability</th>
                  <th className="py-3 px-4">Status</th>
                  <th className="py-3 px-4">Hits</th>
                  <th className="py-3 px-4" title="Request → deployed in monitor mode">Request → protected</th>
                  <th className="py-3 px-4">Requested</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border font-body-sm text-body-sm">
                {visible.length === 0 && (
                  <tr>
                    <td colSpan={6} className="py-8 px-4 text-center text-on-surface-variant">
                      {patches.length === 0 ? 'No virtual patches yet.' : 'No active virtual patches.'}
                    </td>
                  </tr>
                )}
                {visible.map((p) => (
                  <tr
                    key={p.id}
                    onClick={() => setSelectedId(p.id)}
                    className={`hover:bg-hover cursor-pointer ${selectedId === p.id ? 'bg-hover' : ''}`}
                  >
                    <td className="py-2 px-4 font-data-mono text-data-mono text-text-primary whitespace-nowrap">{p.ruleName}</td>
                    <td className="py-2 px-4">
                      <div className="text-on-surface truncate max-w-[360px]" title={p.vulnerabilitySummary ?? ''}>
                        {p.vulnerabilitySummary ?? p.vulnerabilityId}
                      </div>
                    </td>
                    <td className="py-2 px-4">
                      <Badge status={p.status} />
                    </td>
                    <td className="py-2 px-4 text-on-surface">{p.hits}</td>
                    <td className="py-2 px-4 text-on-surface-variant whitespace-nowrap">
                      {formatDuration(between(p.requestedAt, p.deployedAt))}
                    </td>
                    <td className="py-2 px-4 text-on-surface-variant whitespace-nowrap">
                      {p.requestedAt ? new Date(p.requestedAt).toLocaleString() : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </div>

      {/* Yama detayı */}
      <div
        className={`absolute top-0 right-0 h-full w-full md:w-[60%] bg-surface border-l border-border shadow-[-10px_0_30px_rgba(0,0,0,0.5)] transform transition-transform duration-300 ease-in-out z-20 flex flex-col ${
          selected ? 'translate-x-0' : 'translate-x-full'
        }`}
      >
        {selected && (
          <>
            <div className="flex items-center justify-between p-4 border-b border-border gap-3">
              <div className="flex items-center gap-3 min-w-0">
                <h3 className="font-headline-sm text-headline-sm font-bold text-text-primary truncate font-data-mono">{selected.ruleName}</h3>
                <Badge status={selected.status} />
              </div>
              <button className="text-on-surface-variant hover:text-text-primary" onClick={() => setSelectedId(null)}>
                <span className="material-symbols-outlined">close</span>
              </button>
            </div>

            <div className="flex-1 overflow-auto p-4 flex flex-col gap-6">
              <div>
                <p className="font-body-md text-body-md text-text-primary">{selected.vulnerabilitySummary}</p>
                <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
                  {selected.vulnerabilityId} · {statusHint[selected.status]}
                </p>
                {selected.rejectReason && <p className="font-body-sm text-body-sm text-error mt-1">Reason: {selected.rejectReason}</p>}
              </div>

              {actionError && <p className="font-body-sm text-body-sm text-error">{actionError}</p>}

              {/* Duruma göre işlemler (onay, engelleme, ret, emeklilik ADMIN ister; yetki yoksa Manager hatası görünür) */}
              <div className="flex flex-wrap gap-2">
                {selected.status === 'TESTED' && (
                  <button
                    disabled={busy}
                    onClick={() =>
                      confirmRun(
                        `Approve ${selected.ruleName}? The test gate runs again and the rule is deployed to agents in monitor mode.`,
                        () => approveVirtualPatch(selected.id),
                        'Onaylanamadı',
                      )
                    }
                    className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-primary disabled:opacity-50"
                  >
                    Approve (monitor)
                  </button>
                )}
                {selected.status === 'MONITOR' && (
                  <button
                    disabled={busy}
                    onClick={() =>
                      confirmRun(
                        `Enforce ${selected.ruleName}? Matching requests will ban the source IP (allowlist still applies).`,
                        () => enforceVirtualPatch(selected.id),
                        'Engellemeye alınamadı',
                      )
                    }
                    className="bg-error/90 text-on-error font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-error disabled:opacity-50"
                  >
                    Enforce (block)
                  </button>
                )}
                {(selected.status === 'MONITOR' || selected.status === 'ENFORCE') && (
                  <button
                    disabled={busy}
                    onClick={() =>
                      confirmRun(
                        `Retire ${selected.ruleName}? The rule is removed from agents.`,
                        () => retireVirtualPatch(selected.id),
                        'Emekliye ayrılamadı',
                      )
                    }
                    className="px-3 py-1.5 border border-border rounded hover:bg-hover text-text-primary font-body-sm disabled:opacity-50"
                  >
                    Retire
                  </button>
                )}
                {!closed.includes(selected.status) && (
                  <button
                    disabled={busy}
                    onClick={() => reject(selected)}
                    className="px-3 py-1.5 border border-border rounded hover:bg-hover hover:border-error text-text-primary font-body-sm disabled:opacity-50"
                  >
                    Reject
                  </button>
                )}
              </div>

              <div className="grid grid-cols-2 md:grid-cols-4 gap-4 font-body-sm text-body-sm">
                <div>
                  <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Hits</p>
                  <p className="text-text-primary font-headline-sm text-headline-sm">{selected.hits}</p>
                </div>
                <div title="Request → deployed in monitor mode">
                  <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Request → protected</p>
                  <p className="text-text-primary">{formatDuration(between(selected.requestedAt, selected.deployedAt))}</p>
                </div>
                <div title="Public announcement → deployed (TÜBİTAK H4)">
                  <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Announced → protected</p>
                  <p className="text-text-primary">{formatDuration(selected.protectionDelaySeconds)}</p>
                </div>
                <div>
                  <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">People</p>
                  <p className="text-on-surface">
                    {selected.requestedBy ?? '—'}
                    {selected.approvedBy ? ` → ${selected.approvedBy}` : ''}
                  </p>
                </div>
              </div>

              <Section title="Timeline">
                <Timeline p={selected} />
              </Section>

              {report && (
                <Section title="Last test gate report">
                  <ReportView report={report} />
                </Section>
              )}

              {editable.includes(selected.status) ? (
                <>
                  <Section
                    title="1. Request package"
                    right={
                      <div className="flex gap-3">
                        {pkg && (
                          <button onClick={copyPackage} className="text-primary font-body-sm text-[11px] hover:underline flex items-center gap-1">
                            <span className="material-symbols-outlined text-[14px]">{copied ? 'check' : 'content_copy'}</span>
                            {copied ? 'Copied' : 'Copy'}
                          </button>
                        )}
                        <button onClick={() => loadPackage(selected)} className="text-primary font-body-sm text-[11px] hover:underline">
                          {pkg ? 'Reload' : 'Show'}
                        </button>
                      </div>
                    }
                  >
                    <p className="font-body-sm text-body-sm text-on-surface-variant">
                      Give the package to an assistant (it contains no server names, IPs or paths) and paste the rule and tests below.
                    </p>
                    {pkg && (
                      <pre className="bg-background border border-border rounded p-3 font-data-mono text-[11px] text-text-primary whitespace-pre-wrap break-words max-h-64 overflow-auto">
                        {pkg}
                      </pre>
                    )}
                  </Section>

                  <Section title={`2. Rule (rules/virtual-patches/${selected.ruleName}.yaml)`}>
                    <textarea value={yaml} onChange={(e) => setYaml(e.target.value)} spellCheck={false} className={textareaClass} />
                  </Section>
                  <Section title={`3. Tests (rules/tests/virtual-patches/${selected.ruleName}.yaml)`}>
                    <textarea value={testsYaml} onChange={(e) => setTestsYaml(e.target.value)} spellCheck={false} className={textareaClass} />
                  </Section>

                  <div className="flex flex-wrap items-center gap-3">
                    <select
                      value={createdBy}
                      onChange={(e) => setCreatedBy(e.target.value as 'MANUAL' | 'AI_MANUAL')}
                      className="bg-background border border-border text-on-surface font-body-sm text-body-sm rounded px-2 py-1.5 h-8"
                    >
                      <option value="AI_MANUAL">Written with an assistant</option>
                      <option value="MANUAL">Written by hand</option>
                    </select>
                    <button
                      disabled={busy || !yaml.trim() || !testsYaml.trim()}
                      onClick={() => run(() => submitDraft(selected.id, yaml, testsYaml, createdBy), 'Taslak gönderilemedi')}
                      className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-primary disabled:opacity-50"
                    >
                      {busy ? 'Running test gate...' : 'Submit to test gate'}
                    </button>
                    {caps?.apiDraft && (
                      <button
                        disabled={busy}
                        onClick={() => run(() => generateDraft(selected.id), 'Taslak üretilemedi')}
                        className="px-3 py-1.5 border border-border rounded hover:bg-hover text-text-primary font-body-sm disabled:opacity-50"
                      >
                        Generate with API
                      </button>
                    )}
                  </div>
                </>
              ) : (
                selected.yaml && (
                  <Section title="Deployed rule">
                    <pre className="bg-background border border-border rounded p-3 font-data-mono text-[11px] text-text-primary whitespace-pre-wrap break-words">
                      {selected.yaml}
                    </pre>
                  </Section>
                )
              )}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
