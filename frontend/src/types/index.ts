export type AgentStatus = 'online' | 'offline' | 'high-load' | 'unresponsive';

export type EventSeverityLevel = 'info' | 'low' | 'medium' | 'high' | 'critical';

export interface AgentResponse {
  id: number;
  hostname: string;
  isOnline: boolean;
  lastSeen: string | null;
  createdAt: string;
  revokedAt: string | null; // dolu → iptal edildi; key geçersiz, yalnız geçmişi görünür
  rulesVersion: string | null; // Agent'ın çalıştırdığı kural sürümü (heartbeat)
  rulesInSync: boolean | null; // null → bilinmiyor (Agent sürüm bildirmedi ya da Manager'da kural seti yok)
}

export interface EventResponse {
  id: number;
  agentId: number;
  agentHostname: string;
  eventType: string;
  timestamp: string;
  severity: number;
  rawData: string;
  sourceIp: string | null;
  // Agent'taki YAML kuralı: hangi kural, hangi alanda, neyi yakaladı (eski event'lerde null)
  rule: string | null;
  matchField: string | null;
  matched: string | null;
  // Parser'ın ayrıştırdığı alanlar (nginx-access: method, url, status, userAgent, referer...)
  parser: string | null;
  fields: Record<string, string> | null;
  observedAt: string | null;
  queued: boolean;
}

export interface DashboardSummary {
  totalAgents: number;
  onlineAgents: number;
  eventsTotal: number;
  criticalEventsToday: number;
  activeBlocks: number;
}

export interface TimelinePoint {
  hour: string;
  low: number;
  medium: number;
  high: number;
  critical: number;
}

export interface EventTypeCount {
  type: string;
  count: number;
  percentage: number;
}

export interface Page<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
  first: boolean;
  last: boolean;
  numberOfElements: number;
  empty: boolean;
}

export type CommandStatus = 'PENDING' | 'DELIVERED' | 'COMPLETED' | 'FAILED';

export interface CommandResponse {
  id: number;
  commandType: string;
  payload: string | null;
  status: CommandStatus;
  result: string | null;
  createdAt: string;
  completedAt: string | null;
}

// Agent'taki detector'ların ve executor'ların ürettiği event tipleri
// Kural setinde tanımlı olmayan ama sistemin ürettiği türler; Events filtresi bunlara /api/rules'taki türleri ekler
export const EVENT_TYPES = ['SQL_INJECTION', 'DB_AUTH_FAILURE', 'SUSPICIOUS_SYSTEM_ACTIVITY', 'IP_BLOCKED', 'VIRTUAL_PATCH'] as const;

// Agent'ın desteklediği komutlar (CommandExecutor implementasyonları).
// IP engelleme komutla değil, ban kararlarıyla (Blocks sayfası) yapılır.
export const COMMAND_TYPES = ['PING'] as const;

export type DecisionStatus = 'ACTIVE' | 'EXPIRED' | 'REVOKED';

export interface DecisionResponse {
  id: number;
  value: string;
  scope: 'GLOBAL' | 'AGENT';
  type: string;
  origin: 'SCENARIO' | 'MANUAL' | 'ML';
  scenario: string | null;
  reason: string | null;
  targetAgentId: number | null;
  targetAgentHostname: string | null;
  alertId: number | null;
  alertEventsCount: number | null;
  alertAgentHostname: string | null;
  createdBy: string | null;
  createdAt: string;
  expiresAt: string;
  revokedAt: string | null;
  revokedBy: string | null;
  status: DecisionStatus;
  // simulate modundaki kuralın kararı (Madde 8): Agent'a gitmez, ufw değişmez
  simulated: boolean;
}

// Simülasyon sekmesi (Madde 8): GET /api/simulation
export interface SimulationRule {
  rule: string;
  mode: string | null; // kuralın şu anki modu; kural setinde yoksa null
  alerts: number;
  bans: number;
  allowlisted: number;
  ips: number;
  lastAt: string | null;
}

export interface SimulationSummary {
  globalSimulation: boolean;
  days: number;
  rules: SimulationRule[];
}

// builtIn = true → Manager config'inden gelir (security.whitelisted-ips), id'si yoktur ve silinemez
export interface AllowlistEntry {
  id: number | null;
  value: string;
  reason: string | null;
  createdBy: string | null;
  createdAt: string | null;
  expiresAt: string | null;
  builtIn: boolean;
}

// Madde 18b: kısmi güvenilir IP (yalnız skipTrusted kurallardan muaf; SQLi, scan-rce, sanal yama yine banlar)
export interface TrustedIp {
  id: number;
  ip: string;
  source: 'MANUAL' | 'LOGIN';
  reason: string | null;
  createdBy: string;
  createdAt: string;
  expiresAt: string;
}

// Madde 18c: giriş koruması (Basic Auth) sitesi; parola hash'i yanıtta yoktur
export interface LoginSite {
  id: number;
  agentId: number;
  agentHostname: string;
  serverName: string;
  enabled: boolean;
  wordpressTemplate: boolean;
  extraPaths: string[];
  protectedPaths: string[];
  rememberDays: number;
  users: { id: number; username: string; createdAt: string; passwordChangedAt: string }[];
  fixedIps: { id: number; value: string; reason: string | null; createdAt: string }[];
  createdAt: string;
  updatedAt: string;
  // Madde 18d: Agent'taki durum
  applyState: 'UNKNOWN' | 'PENDING' | 'APPLIED' | 'NO_INCLUDE' | 'ERROR';
  applyMessage: string | null;
}

export interface AllowlistCreated {
  entry: AllowlistEntry;
  revokedDecisions: number;
}

// Madde 17: zafiyet bulguları (GET /api/vulnerabilities/findings, DtoFinding)
export type FindingPriority = 'P1' | 'P2' | 'P3';
export type FindingStatus = 'OPEN' | 'ACCEPTED_RISK' | 'VIRTUALLY_PATCHED' | 'FIXED';

export interface Finding {
  id: number;
  agentId: number;
  hostname: string;
  vulnerabilityId: string;
  source: string;
  aliases: string[];
  summary: string | null;
  cvss: number | null;
  severityLabel: string | null;
  kev: boolean;
  epss: number | null;
  publishedAt: string | null;
  ecosystem: string;
  packageName: string;
  binaries: string[];
  installedVersion: string;
  fixedVersion: string | null;
  path: string | null;
  exposed: boolean;
  priority: FindingPriority;
  status: FindingStatus;
  firstSeen: string;
  lastSeen: string;
  closedAt: string | null;
  recommendedCommand: string | null;
  references: string[];
}

export interface VulnerabilitySummary {
  openByPriority: Record<FindingPriority, number>;
  open: number;
  acceptedRisk: number;
  virtuallyPatched: number;
  fixed: number;
  lastSyncAt: string | null;
  lastSyncError: string | null;
  sources: Record<string, boolean>;
}

// Madde 17.6: sanal yama yaşam döngüsü (GET /api/virtual-patches, DtoVirtualPatch)
export type VirtualPatchStatus = 'REQUESTED' | 'DRAFT' | 'TESTED' | 'APPROVED' | 'MONITOR' | 'ENFORCE' | 'RETIRED' | 'REJECTED';

export interface VirtualPatch {
  id: number;
  vulnerabilityId: string;
  vulnerabilitySummary: string | null;
  ruleName: string;
  status: VirtualPatchStatus;
  yaml: string | null;
  testsYaml: string | null;
  testReport: string | null; // JSON metni, bkz. GateReport
  createdBy: string | null;
  requestedBy: string | null;
  approvedBy: string | null;
  rejectReason: string | null;
  announcedAt: string | null;
  requestedAt: string | null;
  draftedAt: string | null;
  testedAt: string | null;
  approvedAt: string | null;
  deployedAt: string | null;
  enforcedAt: string | null;
  retiredAt: string | null;
  protectionDelaySeconds: number | null; // duyuru → monitor
  enforceDelaySeconds: number | null; // duyuru → engelleme
  hits: number;
}

/** Test kapısı raporu (VirtualPatchService.gate). */
export interface GateReport {
  passed: boolean;
  schema?: { ok: boolean; error?: string };
  tests?: {
    detector: string | null;
    cases: { kind: 'MATCH' | 'NO_MATCH' | 'KNOWN_FALSE_POSITIVE'; name: string | null; passed: boolean; message: string | null }[];
    error: string | null;
  };
  replay?: { skipped?: string; files?: number; lines?: number; hits?: number; samples?: string[] };
  warnings?: string[];
}

// Madde 17.2: yazılım envanteri (GET /api/inventory?agentId=, DtoInventoryResponse)
export interface InventoryItem {
  ecosystem: string;
  name: string;
  sourceName: string | null;
  version: string;
  path: string | null;
  exposed: boolean;
}

export interface InventoryResponse {
  agentId: number;
  hostname: string;
  snapshotId: number | null; // null → Agent henüz envanter göndermedi
  hash: string | null;
  os: string | null;
  receivedAt: string | null;
  matchedAt: string | null;
  snapshotCount: number;
  items: InventoryItem[];
  changes: {
    previousAt: string | null; // null → ilk envanter
    added: InventoryItem[];
    removed: InventoryItem[];
    changed: { ecosystem: string; name: string; path: string | null; fromVersion: string; toVersion: string }[];
  };
}

// Madde 4.5: kural seti durumu (GET /api/rules, DtoRulesStatus). Engine record'ları olduğu gibi gelir.
export interface RuleCondition {
  field: string | null; // null → ham satır
  transforms: string[];
  patterns: string[];
}

export interface RuleDetector {
  name: string;
  description: string | null;
  eventType: string;
  severity: number;
  parsers: string[];
  conditions: RuleCondition[];
  maxLength: number;
  // skipTrusted (Madde 18b): kısmi güvenilir IP'yi bu kural banlamaz
  action: { mode: string; threshold: number; window: string | number; skipTrusted?: boolean } | null;
  meta: { cve: string[]; source: string | null; createdBy: string | null; approvedBy: string | null; createdAt: string | number[] | null } | null;
  virtualPatch: boolean;
  appliesTo: { ecosystem: string; name: string; versionRange: string }[];
  file: string | null;
  // Madde 5a: kova (yalnız taşınca olay); Madde 11: ML kuralı (patterns yerine model skoru)
  bucket: { capacity: number; leakspeed: string | number; distinct: string | null; blackhole: string | number } | null;
  model: { name: string; threshold: number } | null;
}

export interface RulesStatus {
  version: string | null;
  loadedAt: string | null;
  rulesDir: string;
  lastError: string | null;
  lastErrorAt: string | null;
  parsers: { name: string; description: string | null; file: string | null }[];
  detectors: RuleDetector[];
  agentsTotal: number;
  agentsInSync: number;
}
