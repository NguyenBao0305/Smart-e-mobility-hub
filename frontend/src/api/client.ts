/** Same-origin transport for the local backend. */
export interface ApiErrorBody {
  code?: string;
  message?: string;
  fieldErrors?: unknown;
  path?: string;
  timestamp?: string;
  traceId?: string;
}
export interface CsrfToken { token: string; headerName: string }
export interface PageResponse<T> { items: T[]; page: number; size: number; totalElements: number; totalPages: number }
export class ApiError extends Error {
  status: number;
  details: ApiErrorBody | undefined;
  constructor(status: number, details: ApiErrorBody | undefined, message: string) {
    super(message); this.name = 'ApiError'; this.status = status; this.details = details;
  }
}
export class NetworkError extends Error {
  constructor() { super('Không thể kết nối máy chủ. Hãy kiểm tra kết nối và thử lại.'); this.name = 'NetworkError'; }
}
export class ApiProtocolError extends Error {
  constructor(message: string) { super(message); this.name = 'ApiProtocolError'; }
}
type RequestOptions = { method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'; body?: unknown; signal?: AbortSignal; query?: Record<string, string | number | boolean | undefined> };
type Fetch = typeof fetch;
const csrfByFetcher = new WeakMap<Fetch, CsrfToken>();

export class ApiClient {
  private fetcher: Fetch;
  constructor(fetcher: Fetch = fetch) { this.fetcher = fetcher; }
  clearCsrf(): void { csrfByFetcher.delete(this.fetcher); }
  private async send(path: string, init: RequestInit, query?: RequestOptions['query']): Promise<Response> {
    if (!path.startsWith('/') || path.startsWith('//') || path.includes('\\') || /[?#]/.test(path)) {
      throw new ApiProtocolError('Đường dẫn API không hợp lệ.');
    }
    const params = new URLSearchParams();
    for (const [key, value] of Object.entries(query || {})) if (value !== undefined) params.set(key, String(value));
    const suffix = params.size ? `?${params}` : '';
    // Native window.fetch needs the browser global as its receiver.
    try { return await this.fetcher.call(globalThis, `/api/v1${path}${suffix}`, { ...init, credentials: 'same-origin' }); }
    catch (error) { if (error instanceof Error && error.name === 'AbortError') throw error; throw new NetworkError(); }
  }
  private async parse(response: Response): Promise<unknown> {
    if (response.status === 204) return undefined;
    const text = await response.text();
    if (!text) return undefined;
    try { return JSON.parse(text) as unknown; }
    catch { if (response.ok) throw new ApiProtocolError('Máy chủ trả dữ liệu không hợp lệ.'); return undefined; }
  }
  private async ensureSuccess(response: Response): Promise<unknown> {
    const payload = await this.parse(response);
    if (!response.ok) {
      if (response.status === 401 || response.status === 403) this.clearCsrf();
      const details = payload && typeof payload === 'object' && !Array.isArray(payload) ? payload as ApiErrorBody : undefined;
      throw new ApiError(response.status, details, details?.message || `Yêu cầu không thành công (HTTP ${response.status}).`);
    }
    return payload;
  }
  async refreshCsrf(signal?: AbortSignal): Promise<void> {
    this.clearCsrf();
    const payload = await this.ensureSuccess(await this.send('/auth/csrf', { method: 'GET', signal }));
    if (!payload || typeof payload !== 'object' || typeof (payload as CsrfToken).token !== 'string' || !(payload as CsrfToken).token || typeof (payload as CsrfToken).headerName !== 'string' || !(payload as CsrfToken).headerName) {
      throw new ApiProtocolError('Máy chủ chưa trả CSRF token hợp lệ.');
    }
    csrfByFetcher.set(this.fetcher, payload as CsrfToken);
  }
  async request<T>(path: string, options: RequestOptions = {}): Promise<T> {
    const method = options.method || 'GET';
    const body = options.body === undefined ? undefined : JSON.stringify(options.body);
    const sendOnce = async (): Promise<unknown> => {
      let csrf = csrfByFetcher.get(this.fetcher);
      if (method !== 'GET' && !csrf) {
        await this.refreshCsrf(options.signal);
        csrf = csrfByFetcher.get(this.fetcher);
      }
      const headers = new Headers({ Accept: 'application/json' });
      if (options.body !== undefined) headers.set('Content-Type', 'application/json');
      if (method !== 'GET' && csrf) headers.set(csrf.headerName, csrf.token);
      const response = await this.send(path, { method, headers, signal: options.signal, body }, options.query);
      return this.ensureSuccess(response);
    };
    let payload: unknown;
    try {
      payload = await sendOnce();
    } catch (error) {
      if (method !== 'GET' && error instanceof ApiError && error.status === 403 && error.details?.code === 'CSRF_INVALID') {
        await this.refreshCsrf(options.signal);
        payload = await sendOnce();
      } else {
        throw error;
      }
    }
    // The server rotates tokens after login/logout. Fetch a fresh token before the next write.
    if (method === 'POST' && (path === '/auth/login' || path === '/auth/logout')) this.clearCsrf();
    return payload as T;
  }
}

/** Collect all pages for local admin selectors and lists. */
export async function getAllPages<T>(client: ApiClient, path: string, query: Record<string, string | number | boolean | undefined> = {}, signal?: AbortSignal): Promise<PageResponse<T>> {
  const first = await client.request<PageResponse<T>>(path, { query: { ...query, page: 0, size: 100 }, signal });
  const items = [...first.items];
  for (let page = 1; page < first.totalPages; page++) {
    const next = await client.request<PageResponse<T>>(path, { query: { ...query, page, size: 100 }, signal });
    items.push(...next.items);
  }
  return { ...first, items };
}
