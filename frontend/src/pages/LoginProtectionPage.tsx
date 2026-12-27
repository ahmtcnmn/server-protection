import { useEffect, useState, type FormEvent } from 'react';
import { listAgents } from '../api/agents';
import { errorMessage } from '../api/client';
import {
  addLoginFixedIp,
  addLoginUser,
  changeLoginPassword,
  createLoginSite,
  deleteLoginFixedIp,
  deleteLoginSite,
  deleteLoginUser,
  getLoginSettings,
  listLoginSites,
  updateLoginSettings,
  updateLoginSite,
  type LoginSiteRequest,
} from '../api/loginProtection';
import { usePolling } from '../hooks/usePolling';
import type { AgentResponse, LoginSite } from '../types';

const field =
  'bg-background border border-border rounded px-3 py-1.5 font-body-sm text-body-sm focus:outline-none focus:border-primary-container';
const button =
  'bg-primary-container text-on-primary-container font-body-sm font-semibold px-3 py-1.5 rounded hover:bg-primary transition-colors disabled:opacity-50';
const ghost = 'px-3 py-1 border border-border rounded hover:bg-hover text-text-primary disabled:opacity-50 font-body-sm text-body-sm';
const MIN_PASSWORD = 10;

function toRequest(s: LoginSite, patch: Partial<LoginSiteRequest> = {}): LoginSiteRequest {
  return {
    agentId: s.agentId,
    serverName: s.serverName,
    enabled: s.enabled,
    wordpressTemplate: s.wordpressTemplate,
    extraPaths: s.extraPaths,
    rememberDays: s.rememberDays,
    ...patch,
  };
}

function splitPaths(text: string) {
  return text
    .split('\n')
    .map((p) => p.trim())
    .filter(Boolean);
}

/**
 * Madde 18c: giriş koruması. Ayarlar Manager'da tutulur; Agent nginx Basic Auth dosyalarını 18d'de yazar
 * (o zamana kadar bu sayfa yalnız ayarları kaydeder, sunucuda bir şey değişmez).
 */
export function LoginProtectionPage() {
  const { data: sites, loading, error, refresh } = usePolling(() => listLoginSites(), [], 30000);
  const [agents, setAgents] = useState<AgentResponse[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  useEffect(() => {
    listAgents({ size: 100 })
      .then((p) => setAgents(p.content.filter((a) => !a.revokedAt)))
      .catch(() => setAgents([]));
  }, []);

  const run = (p: Promise<unknown>, ok: string, fail: string) => {
    setActionError(null);
    setNotice(null);
    return p
      .then(() => {
        setNotice(ok);
        refresh();
      })
      .catch((err) => {
        setActionError(errorMessage(err, fail));
        throw err;
      });
  };

  return (
    <div className="p-container-padding flex-1 flex flex-col gap-4">
      <div>
        <h2 className="font-headline-lg text-headline-lg text-text-primary tracking-tight">Login Protection</h2>
        <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
          Password-protect login and admin paths with nginx Basic Auth. Fixed IPs pass without a password; wrong passwords
          count towards a ban; a successful login trusts the IP for a while (only scan/brute-force rules ignore it).
        </p>
        <p className="font-body-sm text-body-sm text-on-surface-variant mt-1">
          The Agent applies changes at its next heartbeat (nginx -t, then reload; on error the old files are restored). Each
          site's nginx server block needs a one-time include line, shown below when missing.
        </p>
      </div>

      {notice && <p className="font-body-sm text-body-sm text-primary">{notice}</p>}
      {actionError && <p className="font-body-sm text-body-sm text-error">{actionError}</p>}

      <SettingsCard onSaved={(v) => setNotice(`Max attempts set to ${v}.`)} onError={setActionError} />
      <AddSiteForm agents={agents} run={run} />

      {loading && !sites && <div className="text-on-surface-variant font-body-sm text-body-sm">Loading...</div>}
      {error && !sites && <div className="text-error font-body-sm text-body-sm">Failed to load data.</div>}
      {sites && sites.length === 0 && <div className="text-on-surface-variant font-body-sm text-body-sm">No protected sites yet.</div>}
      {sites?.map((s) => <SiteCard key={s.id} site={s} run={run} />)}
    </div>
  );
}

type Run = (p: Promise<unknown>, ok: string, fail: string) => Promise<void>;

function SettingsCard({ onSaved, onError }: { onSaved: (v: number) => void; onError: (e: string) => void }) {
  const [value, setValue] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    getLoginSettings()
      .then((s) => setValue(s.maxAttempts))
      .catch(() => setValue(3));
  }, []);
  const save = (e: FormEvent) => {
    e.preventDefault();
    if (value == null) return;
    setBusy(true);
    updateLoginSettings(value)
      .then((s) => onSaved(s.maxAttempts))
      .catch((err) => onError(errorMessage(err, 'Ayar kaydedilemedi')))
      .finally(() => setBusy(false));
  };
  return (
    <form onSubmit={save} className="bg-surface border border-border rounded p-4 flex flex-wrap items-center gap-3">
      <span className="font-body-sm text-body-sm text-text-primary">Wrong passwords before ban (all sites, 10 min):</span>
      <input
        type="number"
        min={1}
        max={20}
        value={value ?? ''}
        onChange={(e) => setValue(Number(e.target.value))}
        className={`${field} w-20`}
      />
      <button type="submit" disabled={busy || value == null} className={button}>
        {busy ? '...' : 'Save'}
      </button>
    </form>
  );
}

function AddSiteForm({ agents, run }: { agents: AgentResponse[]; run: Run }) {
  const [agentId, setAgentId] = useState<number | ''>('');
  const [serverName, setServerName] = useState('');
  const [wordpress, setWordpress] = useState(true);
  const [paths, setPaths] = useState('');
  const [remember, setRemember] = useState(1);
  const [busy, setBusy] = useState(false);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (agentId === '') return;
    setBusy(true);
    run(
      createLoginSite({
        agentId,
        serverName: serverName.trim(),
        enabled: false,
        wordpressTemplate: wordpress,
        extraPaths: splitPaths(paths),
        rememberDays: remember,
      }),
      `${serverName.trim()} added (disabled). Add a user or fixed IP, then enable it.`,
      'Site eklenemedi',
    )
      .then(() => {
        setServerName('');
        setPaths('');
      })
      .catch(() => {})
      .finally(() => setBusy(false));
  };

  return (
    <form onSubmit={submit} className="bg-surface border border-border rounded p-4 flex flex-col gap-3">
      <h3 className="font-headline-sm text-headline-sm text-text-primary">Add site</h3>
      <div className="flex flex-col md:flex-row gap-2">
        <select value={agentId} onChange={(e) => setAgentId(e.target.value ? Number(e.target.value) : '')} className={field}>
          <option value="">Agent…</option>
          {agents.map((a) => (
            <option key={a.id} value={a.id}>
              {a.hostname}
            </option>
          ))}
        </select>
        <input
          value={serverName}
          onChange={(e) => setServerName(e.target.value)}
          placeholder="server_name (e.g. lab.example.com)"
          className={`${field} font-data-mono flex-1`}
        />
        <select value={remember} onChange={(e) => setRemember(Number(e.target.value))} className={field} title="Trust after a successful login">
          <option value={1}>Remember 1 day</option>
          <option value={7}>Remember 7 days</option>
        </select>
      </div>
      <label className="flex items-center gap-2 font-body-sm text-body-sm text-text-primary">
        <input type="checkbox" checked={wordpress} onChange={(e) => setWordpress(e.target.checked)} />
        WordPress template (/wp-login.php, /wp-admin/; admin-ajax.php is never protected)
      </label>
      <textarea
        value={paths}
        onChange={(e) => setPaths(e.target.value)}
        placeholder={'Extra paths, one per line (e.g. /phpmyadmin/)'}
        rows={2}
        className={`${field} font-data-mono`}
      />
      <div>
        <button type="submit" disabled={busy || agentId === '' || !serverName.trim()} className={button}>
          {busy ? '...' : 'Add site'}
        </button>
      </div>
    </form>
  );
}

function SiteCard({ site, run }: { site: LoginSite; run: Run }) {
  const [editPaths, setEditPaths] = useState<string | null>(null);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [password2, setPassword2] = useState('');
  const [ip, setIp] = useState('');
  const [ipReason, setIpReason] = useState('');
  const [localError, setLocalError] = useState<string | null>(null);

  const canEnable = site.users.length > 0 || site.fixedIps.length > 0;

  const toggle = () =>
    run(
      updateLoginSite(site.id, toRequest(site, { enabled: !site.enabled })),
      `${site.serverName} ${site.enabled ? 'disabled' : 'enabled'}.`,
      'Güncellenemedi',
    ).catch(() => {});

  const remove = () => {
    if (!window.confirm(`Delete login protection for ${site.serverName}? Users and fixed IPs are removed too.`)) return;
    run(deleteLoginSite(site.id), `${site.serverName} deleted.`, 'Silinemedi').catch(() => {});
  };

  const savePaths = () => {
    if (editPaths == null) return;
    run(updateLoginSite(site.id, toRequest(site, { extraPaths: splitPaths(editPaths) })), 'Paths saved.', 'Yollar kaydedilemedi')
      .then(() => setEditPaths(null))
      .catch(() => {});
  };

  const addUser = (e: FormEvent) => {
    e.preventDefault();
    setLocalError(null);
    if (password.length < MIN_PASSWORD) return setLocalError(`Parola en az ${MIN_PASSWORD} karakter olmalı`);
    if (password !== password2) return setLocalError('Parolalar aynı değil');
    run(addLoginUser(site.id, username.trim(), password), `User ${username.trim()} added.`, 'Kullanıcı eklenemedi')
      .then(() => {
        setUsername('');
        setPassword('');
        setPassword2('');
      })
      .catch(() => {});
  };

  const changePassword = (userId: number, name: string) => {
    const p = window.prompt(`New password for ${name} (min ${MIN_PASSWORD} characters):`);
    if (p == null) return;
    if (p.length < MIN_PASSWORD) return setLocalError(`Parola en az ${MIN_PASSWORD} karakter olmalı`);
    run(changeLoginPassword(site.id, userId, p), `Password changed for ${name}.`, 'Parola değiştirilemedi').catch(() => {});
  };

  const addIp = (e: FormEvent) => {
    e.preventDefault();
    run(addLoginFixedIp(site.id, ip.trim(), ipReason.trim() || undefined), `${ip.trim()} added.`, 'Sabit IP eklenemedi')
      .then(() => {
        setIp('');
        setIpReason('');
      })
      .catch(() => {});
  };

  return (
    <div className="bg-surface border border-border rounded p-4 flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <span className="material-symbols-outlined text-[18px] text-on-surface-variant">{site.enabled ? 'lock' : 'lock_open'}</span>
          <span className="font-data-mono text-data-mono text-text-primary">{site.serverName}</span>
          <span className="text-on-surface-variant font-body-sm text-body-sm">on {site.agentHostname}</span>
          <span
            className={`px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] ${
              site.enabled ? 'bg-primary/15 text-primary border-primary/30' : 'bg-surface-variant text-on-surface-variant border-border'
            }`}
          >
            {site.enabled ? 'ENABLED' : 'DISABLED'}
          </span>
          <span className="text-on-surface-variant font-body-sm text-body-sm">remember {site.rememberDays}d</span>
          <ApplyBadge site={site} />
        </div>
        <div className="flex gap-2">
          <button
            onClick={toggle}
            disabled={!site.enabled && !canEnable}
            title={!site.enabled && !canEnable ? 'Add a user or fixed IP first' : ''}
            className={ghost}
          >
            {site.enabled ? 'Disable' : 'Enable'}
          </button>
          <button onClick={remove} className={`${ghost} hover:border-error`}>
            Delete
          </button>
        </div>
      </div>

      {localError && <p className="font-body-sm text-body-sm text-error">{localError}</p>}
      {site.applyMessage && site.applyState !== 'APPLIED' && (
        <p className={`font-body-sm text-body-sm ${site.applyState === 'ERROR' || site.applyState === 'NO_INCLUDE' ? 'text-error' : 'text-on-surface-variant'}`}>
          {site.applyMessage}
        </p>
      )}

      <div className="flex flex-col gap-1">
        <span className="font-label-caps text-label-caps text-on-surface-variant">Protected paths</span>
        {editPaths == null ? (
          <div className="flex flex-wrap items-center gap-2">
            {site.protectedPaths.map((p) => (
              <span key={p} className="font-data-mono text-data-mono text-text-primary border border-border rounded px-1.5 py-0.5">
                {p}
              </span>
            ))}
            <button onClick={() => setEditPaths(site.extraPaths.join('\n'))} className={ghost}>
              Edit extra paths
            </button>
          </div>
        ) : (
          <div className="flex flex-col gap-2">
            <textarea value={editPaths} onChange={(e) => setEditPaths(e.target.value)} rows={3} className={`${field} font-data-mono`} />
            <div className="flex gap-2">
              <button onClick={savePaths} className={button}>
                Save
              </button>
              <button onClick={() => setEditPaths(null)} className={ghost}>
                Cancel
              </button>
            </div>
          </div>
        )}
      </div>

      <div className="grid md:grid-cols-2 gap-4">
        <div className="flex flex-col gap-2">
          <span className="font-label-caps text-label-caps text-on-surface-variant">Users</span>
          {site.users.length === 0 && <span className="text-on-surface-variant font-body-sm text-body-sm">No users.</span>}
          {site.users.map((u) => (
            <div key={u.id} className="flex items-center justify-between gap-2 font-body-sm text-body-sm">
              <span className="font-data-mono text-text-primary">{u.username}</span>
              <span className="text-on-surface-variant text-[11px]">password set {new Date(u.passwordChangedAt).toLocaleDateString()}</span>
              <span className="flex gap-1">
                <button onClick={() => changePassword(u.id, u.username)} className={ghost}>
                  Password
                </button>
                <button
                  onClick={() =>
                    window.confirm(`Remove user ${u.username}?`) &&
                    run(deleteLoginUser(site.id, u.id), `User ${u.username} removed.`, 'Kullanıcı silinemedi').catch(() => {})
                  }
                  className={`${ghost} hover:border-error`}
                >
                  Remove
                </button>
              </span>
            </div>
          ))}
          <form onSubmit={addUser} className="flex flex-col gap-2 mt-1">
            <input value={username} onChange={(e) => setUsername(e.target.value)} placeholder="username" autoComplete="off" className={`${field} font-data-mono`} />
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="password" autoComplete="new-password" className={field} />
            <input type="password" value={password2} onChange={(e) => setPassword2(e.target.value)} placeholder="repeat password" autoComplete="new-password" className={field} />
            <div>
              <button type="submit" disabled={!username.trim() || !password} className={button}>
                Add user
              </button>
            </div>
          </form>
        </div>

        <div className="flex flex-col gap-2">
          <span className="font-label-caps text-label-caps text-on-surface-variant">Fixed IPs (no password)</span>
          {site.fixedIps.length === 0 && <span className="text-on-surface-variant font-body-sm text-body-sm">No fixed IPs.</span>}
          {site.fixedIps.map((f) => (
            <div key={f.id} className="flex items-center justify-between gap-2 font-body-sm text-body-sm">
              <span className="font-data-mono text-text-primary">{f.value}</span>
              <span className="text-on-surface-variant truncate max-w-[160px]" title={f.reason ?? ''}>
                {f.reason ?? ''}
              </span>
              <button
                onClick={() =>
                  window.confirm(`Remove fixed IP ${f.value}?`) &&
                  run(deleteLoginFixedIp(site.id, f.id), `${f.value} removed.`, 'Sabit IP silinemedi').catch(() => {})
                }
                className={`${ghost} hover:border-error`}
              >
                Remove
              </button>
            </div>
          ))}
          <form onSubmit={addIp} className="flex flex-col md:flex-row gap-2 mt-1">
            <input value={ip} onChange={(e) => setIp(e.target.value)} placeholder="203.0.113.7 or /24" className={`${field} font-data-mono`} />
            <input value={ipReason} onChange={(e) => setIpReason(e.target.value)} placeholder="reason" maxLength={255} className={`${field} flex-1`} />
            <button type="submit" disabled={!ip.trim()} className={button}>
              Add
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}

const applyStyles: Record<LoginSite['applyState'], { label: string; cls: string; title: string }> = {
  UNKNOWN: { label: 'AGENT ?', cls: 'bg-surface-variant text-on-surface-variant border-border', title: 'Agent has not reported yet' },
  PENDING: { label: 'PENDING', cls: 'bg-warning/15 text-warning border-warning/30', title: 'Agent applies it at the next heartbeat' },
  APPLIED: { label: 'APPLIED', cls: 'bg-primary/15 text-primary border-primary/30', title: 'nginx has these settings' },
  NO_INCLUDE: { label: 'NO INCLUDE', cls: 'bg-error/15 text-error border-error/30', title: 'include line missing in the nginx server block' },
  ERROR: { label: 'ERROR', cls: 'bg-error/15 text-error border-error/30', title: 'Agent could not apply the settings' },
};

function ApplyBadge({ site }: { site: LoginSite }) {
  const st = applyStyles[site.applyState] ?? applyStyles.UNKNOWN;
  return (
    <span title={site.applyMessage ?? st.title} className={`px-1.5 py-0.5 rounded-sm border font-label-caps text-[10px] ${st.cls}`}>
      {st.label}
    </span>
  );
}
