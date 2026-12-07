import type { RealtimeConnectionStatus } from '@/stores/realtimeStore';

export interface SseFrame {
  event: string;
  data: string;
}

export interface SseClientOptions {
  url?: string;
  getAccessToken: () => string | null;
  refreshAccessToken: (tokenUsed?: string) => Promise<string>;
  onEvent: (frame: SseFrame) => void;
  onStatusChange?: (status: RealtimeConnectionStatus) => void;
  onAuthFailed?: (error: unknown) => void;
  fetchFn?: typeof fetch;
  baseDelayMs?: number;
  maxDelayMs?: number;
  randomFn?: () => number;
}

export interface SseClient {
  start: () => void;
  stop: () => void;
}

/**
 * 增量 SSE 帧解析器：
 * - 正确处理跨 chunk 拆分及 `\r\n` / `\n` / `\r` 换行
 * - 静默忽略 `:heartbeat` 等注释行
 * - 拼接多行 `data:` 字段并于空行派发帧
 */
export function createSseParser(onFrame: (frame: SseFrame) => void) {
  let buffer = '';
  let eventName = '';
  let dataLines: string[] = [];

  const flushFrame = () => {
    if (eventName || dataLines.length > 0) {
      onFrame({
        event: eventName || 'message',
        data: dataLines.join('\n'),
      });
      eventName = '';
      dataLines = [];
    }
  };

  const processLine = (line: string) => {
    if (line === '') {
      flushFrame();
      return;
    }
    if (line.startsWith(':')) {
      // 保活注释行（如 :heartbeat）静默忽略
      return;
    }
    const colonIdx = line.indexOf(':');
    const field = colonIdx === -1 ? line : line.slice(0, colonIdx);
    let value = colonIdx === -1 ? '' : line.slice(colonIdx + 1);
    if (value.startsWith(' ')) {
      value = value.slice(1);
    }
    if (field === 'event') {
      eventName = value;
    } else if (field === 'data') {
      dataLines.push(value);
    }
  };

  const consumeLines = (flushRemainder: boolean) => {
    let cursor = 0;
    while (cursor < buffer.length) {
      const lf = buffer.indexOf('\n', cursor);
      const cr = buffer.indexOf('\r', cursor);

      let eol = -1;
      let skip = 1;

      if (cr !== -1 && (lf === -1 || cr < lf)) {
        // 若 \r 恰好位于 chunk 末尾且尚未流结束，留给下一 chunk 判断是否为 \r\n
        if (cr === buffer.length - 1 && !flushRemainder) {
          break;
        }
        eol = cr;
        skip = buffer[cr + 1] === '\n' ? 2 : 1;
      } else if (lf !== -1) {
        eol = lf;
        skip = 1;
      } else {
        break;
      }

      processLine(buffer.slice(cursor, eol));
      cursor = eol + skip;
    }

    buffer = buffer.slice(cursor);
    if (flushRemainder && buffer.length > 0) {
      processLine(buffer);
      buffer = '';
      flushFrame();
    }
  };

  return {
    feed(chunk: string) {
      if (!chunk) return;
      buffer += chunk;
      consumeLines(false);
    },
    end() {
      consumeLines(true);
      flushFrame();
    },
  };
}

function isSignalCompatibleWithFetch(signal: AbortSignal): boolean {
  if (typeof Request === 'undefined') return true;
  try {
    new Request('http://localhost', { signal });
    return true;
  } catch {
    return false;
  }
}

/**
 * 基于 fetch + ReadableStream 的 SSE 客户端（支持 Authorization: Bearer 与 401 Single-Flight 刷新）。
 */
export function createSseClient(options: SseClientOptions): SseClient {
  const {
    url = '/api/notifications/stream',
    getAccessToken,
    refreshAccessToken,
    onEvent,
    onStatusChange,
    onAuthFailed,
    fetchFn = fetch,
    baseDelayMs = 1_000,
    maxDelayMs = 30_000,
    randomFn = Math.random,
  } = options;

  let started = false;
  let stopped = false;
  let permanentlyDisconnected = false;
  let attempt = 0;
  let consecutive401 = 0;
  let retryTimer: ReturnType<typeof setTimeout> | null = null;
  let activeController: AbortController | null = null;
  let wakeHandlersBound = false;

  const setStatus = (status: RealtimeConnectionStatus) => {
    onStatusChange?.(status);
  };

  const clearRetryTimer = () => {
    if (retryTimer !== null) {
      clearTimeout(retryTimer);
      retryTimer = null;
    }
  };

  const abortActive = () => {
    if (activeController) {
      activeController.abort();
      activeController = null;
    }
  };

  const cleanupListeners = () => {
    if (!wakeHandlersBound) return;
    wakeHandlersBound = false;
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', handleWake);
    }
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', handleWake);
    }
  };

  const permanentStop = (status: RealtimeConnectionStatus = 'disconnected') => {
    if (stopped) return;
    stopped = true;
    clearRetryTimer();
    abortActive();
    cleanupListeners();
    setStatus(status);
  };

  const scheduleReconnect = () => {
    if (stopped || permanentlyDisconnected) return;
    clearRetryTimer();
    setStatus('reconnecting');
    const exp = Math.min(maxDelayMs, baseDelayMs * 2 ** attempt);
    const jitter = Math.round(exp * 0.25 * randomFn());
    attempt = Math.min(attempt + 1, 10);
    retryTimer = setTimeout(() => {
      retryTimer = null;
      void connect();
    }, exp + jitter);
  };

  function handleWake() {
    if (stopped || permanentlyDisconnected) return;
    if (
      typeof document !== 'undefined' &&
      document.visibilityState === 'hidden'
    ) {
      return;
    }
    // 正在等待重连退避时立即恢复连接
    if (retryTimer !== null) {
      clearRetryTimer();
      void connect();
    }
  }

  const bindWakeListeners = () => {
    if (wakeHandlersBound) return;
    wakeHandlersBound = true;
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', handleWake);
    }
    if (typeof window !== 'undefined') {
      window.addEventListener('online', handleWake);
    }
  };

  const connect = async () => {
    if (stopped || permanentlyDisconnected) return;

    const token = getAccessToken();
    if (!token) {
      permanentStop('idle');
      return;
    }

    const controller = new AbortController();
    activeController = controller;
    setStatus(attempt > 0 ? 'reconnecting' : 'connecting');

    try {
      const useSignal =
        fetchFn !== fetch || isSignalCompatibleWithFetch(controller.signal);
      const response = await fetchFn(url, {
        method: 'GET',
        headers: {
          Accept: 'text/event-stream',
          'Cache-Control': 'no-cache',
          Authorization: `Bearer ${token}`,
        },
        ...(useSignal ? { signal: controller.signal } : {}),
      });

      if (stopped || permanentlyDisconnected || controller.signal.aborted) {
        return;
      }

      if (response.status === 401) {
        void response.body?.cancel().catch(() => {});
        consecutive401 += 1;
        if (consecutive401 > 2) {
          const authErr = new Error('SSE 鉴权连续失败');
          permanentlyDisconnected = true;
          permanentStop('disconnected');
          onAuthFailed?.(authErr);
          return;
        }
        try {
          await refreshAccessToken(`Bearer ${token}`);
        } catch (refreshError) {
          permanentlyDisconnected = true;
          permanentStop('disconnected');
          onAuthFailed?.(refreshError);
          return;
        }
        if (!stopped && !permanentlyDisconnected) {
          void connect();
        }
        return;
      }

      if (!response.ok || !response.body) {
        void response.body?.cancel().catch(() => {});
        throw new Error(`SSE 连接失败 (${response.status})`);
      }

      attempt = 0;
      consecutive401 = 0;
      setStatus('connected');

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      const parser = createSseParser((frame) => {
        if (stopped || permanentlyDisconnected) return;
        if (frame.event === 'disconnect') {
          permanentlyDisconnected = true;
          onEvent(frame);
          void reader.cancel().catch(() => {});
          permanentStop('disconnected');
          return;
        }
        onEvent(frame);
      });

      while (!stopped && !permanentlyDisconnected && !controller.signal.aborted) {
        const { value, done } = await reader.read();
        if (done) break;
        if (value) {
          parser.feed(decoder.decode(value, { stream: true }));
        }
      }
      if (stopped || permanentlyDisconnected || controller.signal.aborted) {
        void reader.cancel().catch(() => {});
      }

      if (!stopped && !permanentlyDisconnected) {
        const trailing = decoder.decode();
        if (trailing) parser.feed(trailing);
        parser.end();
        scheduleReconnect();
      }
    } catch (error) {
      if (
        stopped ||
        permanentlyDisconnected ||
        controller.signal.aborted ||
        (error instanceof Error && error.name === 'AbortError')
      ) {
        return;
      }
      scheduleReconnect();
    } finally {
      if (activeController === controller) {
        activeController = null;
      }
    }
  };

  return {
    start() {
      if (started || stopped || permanentlyDisconnected) return;
      started = true;
      bindWakeListeners();
      void connect();
    },
    stop() {
      permanentStop('idle');
    },
  };
}
