const RETRY_STATUSES = new Set([429, 502, 503, 504]);
const MAX_ATTEMPTS = 8;

function wait(ms: number, signal?: AbortSignal): Promise<void> {
    return new Promise((resolve, reject) => {
        if (signal?.aborted) {
            reject(signal.reason ?? new DOMException('Aborted', 'AbortError'));
            return;
        }
        const timer = window.setTimeout(() => {
            signal?.removeEventListener('abort', onAbort);
            resolve();
        }, ms);
        const onAbort = () => {
            window.clearTimeout(timer);
            reject(signal?.reason ?? new DOMException('Aborted', 'AbortError'));
        };
        signal?.addEventListener('abort', onAbort, { once: true });
    });
}

export function flyerImageRetryDelay(attempt: number): number {
    return Math.min(8000, 400 * 2 ** attempt);
}

export async function warmFlyerImage(src: string, signal?: AbortSignal): Promise<boolean> {
    for (let attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
        if (signal?.aborted) {
            return false;
        }
        try {
            const res = await fetch(src, { signal });
            if (res.ok) {
                if (typeof res.arrayBuffer === 'function') {
                    await res.arrayBuffer();
                }
                return true;
            }
            if (!RETRY_STATUSES.has(res.status) || attempt === MAX_ATTEMPTS - 1) {
                return false;
            }
        } catch (error) {
            if (signal?.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
                return false;
            }
            if (attempt === MAX_ATTEMPTS - 1) {
                return false;
            }
        }
        try {
            await wait(flyerImageRetryDelay(attempt), signal);
        } catch {
            return false;
        }
    }
    return false;
}

export async function warmFlyerImages(
    sources: string[],
    concurrency = 4,
    signal?: AbortSignal,
): Promise<void> {
    if (sources.length === 0) {
        return;
    }
    let next = 0;
    const workers = Array.from({ length: Math.min(concurrency, sources.length) }, async () => {
        while (next < sources.length && !signal?.aborted) {
            const src = sources[next];
            next += 1;
            await warmFlyerImage(src, signal);
        }
    });
    await Promise.all(workers);
}
