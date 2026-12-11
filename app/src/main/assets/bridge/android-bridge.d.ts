// HTML APK Studio — Android Bridge SDK 1.0.0 TypeScript Definitions

export type Ref = string;
export type Bytes = string; // Standard Base64 without data: prefix
export type Conflict = 'error' | 'overwrite' | 'rename';
export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };

export type BridgeErrorCode =
  | 'NOT_READY'
  | 'NOT_SUPPORTED'
  | 'MODULE_DISABLED'
  | 'PERMISSION_DENIED'
  | 'ACCESS_DENIED'
  | 'INVALID_ARGUMENT'
  | 'NOT_FOUND'
  | 'ALREADY_EXISTS'
  | 'NOT_DIRECTORY'
  | 'IS_DIRECTORY'
  | 'TOO_LARGE'
  | 'NO_SPACE'
  | 'CANCELLED'
  | 'TIMEOUT'
  | 'NETWORK_ERROR'
  | 'TLS_ERROR'
  | 'IO_ERROR'
  | 'PARTIAL_FAILURE'
  | 'BUSY'
  | 'INTERNAL_ERROR';

export interface AndroidBridgeError extends Error {
  code: BridgeErrorCode;
  details?: Json;
}

export interface ReadyInfo {
  apiVersion: string;
  mode: 'runtime' | 'preview';
  modules: Record<string, boolean>;
}

export type PermissionName = 'MANAGE_EXTERNAL_STORAGE' | 'INTERNET' | 'VIBRATE';

export interface PermissionState {
  name: PermissionName;
  state: 'granted' | 'denied' | 'notDeclared' | 'notSupported';
  canRequest: boolean;
}

export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface FileEntry {
  ref: Ref;
  parentRef: Ref | null;
  name: string;
  kind: 'file' | 'directory';
  size: number | null;
  modifiedAt: number | null;
  mimeType: string | null;
  hidden: boolean;
  readable: boolean;
  writable: boolean;
}

export interface Root {
  ref: Ref;
  name: string;
  kind: 'app' | 'shared' | 'sd' | 'usb' | 'saf';
  readable: boolean;
  writable: boolean;
}

export interface StorageInfo {
  totalBytes: number | null;
  freeBytes: number | null;
  availableBytes: number | null;
}

export interface ListOptions {
  cursor?: string;
  limit?: number;
  includeHidden?: boolean;
  sort?: 'name' | 'size' | 'modified';
  descending?: boolean;
}

export interface SearchOptions {
  recursive?: boolean;
  includeHidden?: boolean;
  limit?: number;
  cursor?: string;
  operationId?: string;
}

export interface TransferOptions {
  conflict?: Conflict;
  operationId?: string;
}

export interface TransferResult {
  ref: Ref;
  bytes: number;
  entries: number;
  operationId: string;
}

export interface HttpBody {
  type: 'json' | 'text' | 'base64' | 'form';
  data: Json;
}

export interface HttpOptions {
  headers?: Record<string, string>;
  body?: HttpBody;
  timeoutMs?: number;
  operationId?: string;
  responseType?: 'text' | 'json' | 'base64';
}

export interface HttpResponse {
  status: number;
  ok: boolean;
  headers: Record<string, string[]>;
  url: string;
  data: Json;
}

export interface DeviceInfo {
  manufacturer: string;
  model: string;
  brand: string;
  androidVersion: string;
  sdkInt: number;
  abis: string[];
}

export interface BatteryInfo {
  levelPercent: number | null;
  charging: boolean | null;
  status: string | null;
}

export interface MemoryInfo {
  totalBytes: number | null;
  availableBytes: number | null;
  lowMemory: boolean;
}

export interface ScreenInfo {
  widthPx: number;
  heightPx: number;
  density: number;
  fontScale: number;
  rotation: 0 | 90 | 180 | 270;
}

export interface NetworkInfo {
  connected: boolean;
  validated: boolean;
  transport: 'wifi' | 'cellular' | 'ethernet' | 'vpn' | 'other' | 'none';
  metered: boolean | null;
}

export interface LocaleInfo {
  languageTag: string;
  locales: string[];
}

export interface TimeZoneInfo {
  id: string;
  offsetMinutes: number;
}

export interface AppInfo {
  name: string;
  packageName: string;
  versionName: string;
  versionCode: number;
  apiVersion: string;
  mode: 'runtime' | 'preview';
}

export interface CapabilitiesInfo {
  apiVersion: string;
  mode: 'runtime' | 'preview';
  modules: Record<string, boolean>;
  permissions: PermissionState[];
  limits: {
    maxBinaryBytes: number;
    maxTextBytes: number;
    maxHttpResponseBytes: number;
    maxZipEntries: number;
    maxZipExpandedBytes: number;
  };
  features: Record<string, boolean>;
}

export interface SystemBarOptions {
  visible?: boolean;
  color?: string;
  darkIcons?: boolean;
}

export interface InsetsInfo {
  top: number;
  right: number;
  bottom: number;
  left: number;
  imeBottom: number;
  edgeToEdge: boolean;
}

export interface OperationProgressEvent {
  operationId: string;
  kind: 'copy' | 'move' | 'zip' | 'unzip' | 'delete' | 'search' | 'download' | 'upload';
  phase: string;
  bytesDone: number;
  bytesTotal: number | null;
  entriesDone: number;
  entriesTotal: number | null;
}

export interface BridgeEventMap {
  operationProgress: OperationProgressEvent;
  permissionsChanged: { permissions: PermissionState[] };
  networkChanged: NetworkInfo;
  insetsChanged: InsetsInfo;
  resume: { at: number };
  pause: { at: number };
  back: { at: number };
}

export interface AndroidBridgeApi {
  readonly apiVersion: string;
  ready(): Promise<ReadyInfo>;

  permissions: {
    check(name: PermissionName): Promise<PermissionState>;
    request(name: PermissionName): Promise<PermissionState>;
    getAll(): Promise<PermissionState[]>;
    openSettings(): Promise<boolean>;
  };

  files: {
    getRoots(): Promise<Root[]>;
    list(directory: Ref, options?: ListOptions): Promise<Page<FileEntry>>;
    stat(ref: Ref): Promise<FileEntry>;
    exists(ref: Ref): Promise<boolean>;
    getParent(ref: Ref): Promise<Ref | null>;
    search(directory: Ref, query: string, options?: SearchOptions): Promise<Page<FileEntry>>;
    getStorageInfo(ref: Ref): Promise<StorageInfo>;
    getMimeType(ref: Ref): Promise<string>;
    mkdir(parent: Ref, name: string): Promise<FileEntry>;
    createFile(parent: Ref, name: string, mimeType?: string): Promise<FileEntry>;
    readText(ref: Ref, options?: { maxBytes?: number }): Promise<string>;
    writeText(ref: Ref, text: string): Promise<FileEntry>;
    readBytes(ref: Ref, offset?: number, length?: number): Promise<{ base64: Bytes; bytesRead: number; eof: boolean }>;
    writeBytes(ref: Ref, base64: Bytes, options?: { offset?: number; truncate?: boolean }): Promise<FileEntry>;
    append(ref: Ref, text: string): Promise<FileEntry>;
    copy(source: Ref, destinationDir: Ref, options?: TransferOptions): Promise<TransferResult>;
    move(source: Ref, destinationDir: Ref, options?: TransferOptions): Promise<TransferResult>;
    rename(ref: Ref, newName: string, options?: { conflict?: Conflict }): Promise<FileEntry>;
    delete(ref: Ref, options?: { recursive?: boolean; operationId?: string }): Promise<{ deleted: boolean }>;
    zip(sources: Ref[], destinationDir: Ref, archiveName: string, options?: TransferOptions): Promise<TransferResult>;
    unzip(archive: Ref, destinationDir: Ref, options?: TransferOptions): Promise<TransferResult>;
    cancelOperation(operationId: string): Promise<boolean>;
    pickFile(options?: { mimeTypes?: string[]; multiple?: boolean; persist?: boolean }): Promise<FileEntry[]>;
    pickDirectory(options?: { persist?: boolean }): Promise<Root>;
    releaseGrant(ref: Ref): Promise<boolean>;
    open(ref: Ref, mimeType?: string): Promise<boolean>;
    share(refs: Ref[]): Promise<boolean>;
    getThumbnail(ref: Ref, options?: { width?: number; height?: number }): Promise<string | null>;
    getContentUrl(ref: Ref): Promise<string>;
    revokeContentUrl(url: string): Promise<boolean>;
  };

  haptics: {
    isSupported(): Promise<boolean>;
    vibrate(ms: number): Promise<boolean>;
    pattern(timings: number[]): Promise<boolean>;
    click(): Promise<boolean>;
    success(): Promise<boolean>;
    error(): Promise<boolean>;
    cancel(): Promise<boolean>;
  };

  clipboard: {
    readText(): Promise<string | null>;
    writeText(text: string): Promise<boolean>;
    hasText(): Promise<boolean>;
    clear(): Promise<boolean>;
  };

  http: {
    request(method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE' | 'HEAD', url: string, options?: HttpOptions): Promise<HttpResponse>;
    get(url: string, options?: HttpOptions): Promise<HttpResponse>;
    post(url: string, options?: HttpOptions): Promise<HttpResponse>;
    put(url: string, options?: HttpOptions): Promise<HttpResponse>;
    patch(url: string, options?: HttpOptions): Promise<HttpResponse>;
    delete(url: string, options?: HttpOptions): Promise<HttpResponse>;
    download(
      url: string,
      destinationDir: Ref,
      filename: string,
      options?: { headers?: Record<string, string>; timeoutMs?: number; conflict?: Conflict; operationId?: string }
    ): Promise<TransferResult>;
    upload(
      url: string,
      file: Ref,
      options?: {
        fieldName?: string;
        fields?: Record<string, string>;
        headers?: Record<string, string>;
        timeoutMs?: number;
        operationId?: string;
        responseType?: 'text' | 'json' | 'base64';
      }
    ): Promise<HttpResponse>;
    cancel(operationId: string): Promise<boolean>;
  };

  device: {
    getInfo(): Promise<DeviceInfo>;
    getBattery(): Promise<BatteryInfo>;
    getMemory(): Promise<MemoryInfo>;
    getStorage(): Promise<StorageInfo>;
    getScreen(): Promise<ScreenInfo>;
    getNetwork(): Promise<NetworkInfo>;
    getLocale(): Promise<LocaleInfo>;
    getTimeZone(): Promise<TimeZoneInfo>;
    getAppInfo(): Promise<AppInfo>;
    getCapabilities(): Promise<CapabilitiesInfo>;
  };

  systemUI: {
    setStatusBar(options: SystemBarOptions): Promise<boolean>;
    setNavigationBar(options: SystemBarOptions): Promise<boolean>;
    setFullscreen(enabled: boolean): Promise<boolean>;
    setEdgeToEdge(enabled: boolean): Promise<boolean>;
    getInsets(): Promise<InsetsInfo>;
  };

  app: {
    getInfo(): Promise<AppInfo>;
    exit(): Promise<boolean>;
    setBackHandler(enabled: boolean): Promise<boolean>;
    defaultBack(): Promise<boolean>;
    openSettings(): Promise<boolean>;
  };

  screen: {
    setOrientation(mode: 'auto' | 'portrait' | 'landscape'): Promise<boolean>;
    setBrightness(value: number | null): Promise<boolean>;
    keepAwake(enabled: boolean): Promise<boolean>;
  };

  share: {
    text(text: string, title?: string): Promise<boolean>;
    files(refs: Ref[]): Promise<boolean>;
  };

  preferences: {
    get(key: string): Promise<Json>;
    set(key: string, value: Json): Promise<boolean>;
    has(key: string): Promise<boolean>;
    remove(key: string): Promise<boolean>;
    keys(): Promise<string[]>;
    clear(): Promise<boolean>;
  };

  dialog: {
    alert(options: { title?: string; message: string; button?: string }): Promise<boolean>;
    confirm(options: { title?: string; message: string; positive?: string; negative?: string }): Promise<boolean>;
    prompt(options: { title?: string; message: string; defaultValue?: string; positive?: string; negative?: string }): Promise<string | null>;
  };

  events: {
    on<K extends keyof BridgeEventMap>(name: K, callback: (data: BridgeEventMap[K]) => void): string;
    off(subscriptionId: string): boolean;
  };
}

declare global {
  interface Window {
    AndroidBridge?: AndroidBridgeApi;
  }
}
