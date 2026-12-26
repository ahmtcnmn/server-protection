import { useState } from 'react';
import { errorMessage } from '../api/client';
import { getRulesStatus, reloadRules } from '../api/rules';
import { usePolling } from '../hooks/usePolling';
import type { RuleDetector } from '../types';

/** ActionSpec.window: Jackson sürümüne göre saniye (sayı) ya da ISO-8601 süre ("PT1M") gelebilir. */
function formatWindow(w: string | number | undefined) {
  if (w == null) return '';
  if (typeof w === 'number') return w >= 60 && w % 60 === 0 ? `${w / 60}m` : `${w}s`;
  const m = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/.exec(w);
  if (!m) return w;
  return [m[1] && `${m[1]}h`, m[2] && `${m[2]}m`, m[3] && `${Number(m[3])}s`].filter(Boolean).join(' ');
}

function actionText(d: RuleDetector) {
  if (!d.action) return '—';
  const mode = d.action.mode.toLowerCase();
  if (mode === 'monitor') return 'monitor';
  return `${mode === 'simulate' ? 'simulate' : 'block'} · ${d.action.threshold} in ${formatWindow(d.action.window)}`;
}

function DetectorRow({ d }: { d: RuleDetector }) {
  const [open, setOpen] = useState(false);
  const monitor = d.action?.mode.toLowerCase() === 'monitor';
  return (
    <>
      <tr onClick={() => setOpen((o) => !o)} className="hover:bg-hover cursor-pointer">
        <td className="py-2 px-4">
          <div className="flex items-center gap-2">
            <span className="material-symbols-outlined text-[16px] text-on-surface-variant">{open ? 'expand_more' : 'chevron_right'}</span>
            <span className="font-data-mono text-data-mono text-text-primary">{d.name}</span>
            {d.virtualPatch && (
              <span className="px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] bg-primary/15 text-primary border-primary/30">VIRTUAL PATCH</span>
            )}
            {d.model && (
              <span
                title={`ML modeli: ${d.model.name}, skor < ${d.model.threshold} anormal`}
                className="px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] bg-warning/15 text-warning border-warning/30"
              >
                ML · {d.model.name}
              </span>
            )}
            {d.action?.skipTrusted && (
              <span
                title="Kısmi güvenilir IP'ler (doğru giriş ya da panelden süreli güven) bu kuralla banlanmaz"
                className="px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] bg-info/15 text-info border-info/30"
              >
                SKIP TRUSTED
              </span>
            )}
            {d.bucket && (
              <span
                title={`Kova: ${d.bucket.capacity} kapasite, ${formatWindow(d.bucket.leakspeed)} sızma${d.bucket.distinct ? `, farklı ${d.bucket.distinct}` : ''}`}
                className="px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] bg-surface-variant text-on-surface-variant border-border"
              >
                BUCKET {d.bucket.capacity}/{formatWindow(d.bucket.leakspeed)}
              </span>
            )}
          </div>
          <div className="text-on-surface-variant text-[11px] pl-6 truncate max-w-[420px]" title={d.description ?? ''}>
            {d.description}
          </div>
        </td>
        <td className="py-2 px-4">
          <span className="border border-border text-on-surface-variant px-1.5 py-0.5 rounded text-[10px] uppercase tracking-wider whitespace-nowrap">
            {d.eventType}
          </span>
        </td>
        <td className="py-2 px-4 text-on-surface">{d.severity}</td>
        <td className={`py-2 px-4 whitespace-nowrap ${monitor ? 'text-info' : 'text-error'}`}>{actionText(d)}</td>
        <td className="py-2 px-4 text-on-surface-variant text-[11px]">{d.parsers.join(', ')}</td>
      </tr>
      {open && (
        <tr className="bg-background/40">
          <td colSpan={5} className="px-10 py-3">
            <div className="flex flex-col gap-3 font-body-sm text-body-sm">
              <p className="text-on-surface-variant text-[11px]">
                File: <span className="font-data-mono">{d.file ?? '—'}</span> · inspects up to {d.maxLength} characters · all conditions must
                match on the same line, any pattern within a condition
              </p>
              {d.conditions.map((c, i) => (
                <div key={i} className="flex flex-col gap-1">
                  <p className="text-on-surface">
                    Condition {i + 1}: <span className="font-data-mono">{c.field ?? 'raw line'}</span>
                    {c.transforms.length > 0 && <span className="text-on-surface-variant"> · {c.transforms.join(' → ')}</span>}
                  </p>
                  {c.patterns.map((p) => (
                    <code key={p} className="block bg-background border border-border rounded px-2 py-1 font-data-mono text-[11px] text-text-primary break-all">
                      {p}
                    </code>
                  ))}
                </div>
              ))}
              {d.appliesTo.length > 0 && (
                <p className="text-on-surface">
                  Runs only where installed:{' '}
                  {d.appliesTo.map((a) => `${a.ecosystem.toLowerCase().replace(/_/g, '-')} ${a.name} ${a.versionRange}`).join('; ')}
                </p>
              )}
              {d.meta && (
                <p className="text-on-surface-variant text-[11px]">
                  {d.meta.cve?.length ? `CVE: ${d.meta.cve.join(', ')} · ` : ''}
                  {d.meta.createdBy ? `created by ${d.meta.createdBy}` : ''}
                  {d.meta.approvedBy ? ` · approved by ${d.meta.approvedBy}` : ''}
                </p>
              )}
            </div>
          </td>
        </tr>
      )}
    </>
  );
}

export function RulesPage() {
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const { data: status, loading, error, refresh } = usePolling(getRulesStatus, [], 30000);

  const reload = () => {
    setBusy(true);
    setNotice(null);
    setActionError(null);
    reloadRules()
      .then((s) => {
        setNotice(`Rules reloaded (version ${s.version ?? '—'}). Agents pick it up on their next heartbeat (≤ 30 s).`);
        refresh();
      })
      .catch((err) => setActionError(errorMessage(err, 'Kurallar yüklenemedi; çalışan set korunuyor')))
      .finally(() => setBusy(false));
  };

  const detectors = status?.detectors ?? [];
  const patches = detectors.filter((d) => d.virtualPatch);
  const regular = detectors.filter((d) => !d.virtualPatch);
  const allInSync = status && status.agentsTotal > 0 && status.agentsInSync === status.agentsTotal;

  return (
    <div className="p-container-padding flex-1 flex flex-col gap-4">
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Rules</h2>
          <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
            Detection rules are YAML files in the rules/ folder, distributed to agents by heartbeat. They are edited in the repository, not
            here.
          </p>
        </div>
        <button
          onClick={reload}
          disabled={busy}
          className="bg-primary-container text-on-primary-container font-body-sm font-semibold px-4 py-1.5 rounded hover:bg-primary transition-colors flex items-center gap-1 disabled:opacity-50"
        >
          <span className="material-symbols-outlined text-[18px]">refresh</span>
          Reload from disk
        </button>
      </div>

      {notice && <p className="font-body-sm text-body-sm text-primary">{notice}</p>}
      {actionError && <p className="font-body-sm text-body-sm text-error">{actionError}</p>}
      {loading && !status && <div className="text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
      {error && !status && <div className="text-error font-body-sm text-body-sm">Failed to load data.</div>}

      {status && (
        <>
          <div className="grid grid-cols-2 md:grid-cols-4 gap-element-gap">
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Version</p>
              <p className="font-data-mono text-data-mono text-text-primary">{status.version ?? '—'}</p>
              <p className="text-on-surface-variant text-[11px]">{status.loadedAt ? `loaded ${new Date(status.loadedAt).toLocaleString()}` : 'not loaded'}</p>
            </div>
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Agents in sync</p>
              <p className={`font-headline-md text-headline-md font-bold ${allInSync ? 'text-success' : 'text-warning'}`}>
                {status.agentsInSync}/{status.agentsTotal}
              </p>
            </div>
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Parsers / detectors</p>
              <p className="font-headline-md text-headline-md font-bold text-text-primary">
                {status.parsers.length} / {regular.length}
              </p>
            </div>
            <div className="bg-surface border border-border rounded p-4">
              <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Virtual patches</p>
              <p className="font-headline-md text-headline-md font-bold text-primary">{patches.length}</p>
            </div>
          </div>

          {status.lastError && (
            <div className="bg-error/10 border border-error/30 rounded p-3 font-body-sm text-body-sm text-error">
              Last load error{status.lastErrorAt ? ` (${new Date(status.lastErrorAt).toLocaleString()})` : ''}: {status.lastError}
              <div className="text-on-surface-variant text-[11px] mt-1">Agents keep running the last valid rule set.</div>
            </div>
          )}

          <div className="bg-surface border border-border rounded overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border font-label-caps text-label-caps text-on-surface-variant">
                  <th className="py-3 px-4">Detector</th>
                  <th className="py-3 px-4">Event type</th>
                  <th className="py-3 px-4">Severity</th>
                  <th className="py-3 px-4">Action</th>
                  <th className="py-3 px-4">Parsers</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border font-body-sm text-body-sm">
                {detectors.length === 0 && (
                  <tr>
                    <td colSpan={5} className="py-8 px-4 text-center text-on-surface-variant">
                      No rules loaded.
                    </td>
                  </tr>
                )}
                {[...regular, ...patches].map((d) => (
                  <DetectorRow key={d.name} d={d} />
                ))}
              </tbody>
            </table>
          </div>

          <div className="bg-surface border border-border rounded p-4 flex flex-col gap-1 font-body-sm text-body-sm">
            <p className="font-label-caps text-label-caps text-on-surface-variant mb-1">Parsers</p>
            {status.parsers.map((p) => (
              <p key={p.name} className="text-on-surface">
                <span className="font-data-mono text-data-mono">{p.name}</span>
                <span className="text-on-surface-variant"> · {p.description ?? ''}</span>
                {p.file && <span className="text-on-surface-variant text-[11px]"> ({p.file})</span>}
              </p>
            ))}
            <p className="text-on-surface-variant text-[11px] mt-2">Folder on the Manager: {status.rulesDir}</p>
          </div>
        </>
      )}
    </div>
  );
}
