import { flyerImageRetryDelay, warmFlyerImage, warmFlyerImages } from './flyerImages';

describe('flyerImages', () => {
    afterEach(() => {
        jest.useRealTimers();
        jest.restoreAllMocks();
    });

    it('retries a 429 until the image is available', async () => {
        jest.useFakeTimers();
        const fetchMock = jest.fn()
            .mockResolvedValueOnce({ ok: false, status: 429 })
            .mockResolvedValueOnce({ ok: true, status: 200, arrayBuffer: async () => new ArrayBuffer(8) });
        globalThis.fetch = fetchMock as unknown as typeof fetch;

        const pending = warmFlyerImage('/api/flyers/1/pages/1?w=320');
        await jest.advanceTimersByTimeAsync(flyerImageRetryDelay(0));
        await expect(pending).resolves.toBe(true);
        expect(fetchMock).toHaveBeenCalledTimes(2);
    });

    it('warms every source with a small worker pool', async () => {
        const fetchMock = jest.fn().mockResolvedValue({
            ok: true,
            status: 200,
            arrayBuffer: async () => new ArrayBuffer(8),
        });
        globalThis.fetch = fetchMock as unknown as typeof fetch;

        await warmFlyerImages(['/a', '/b', '/c'], 2);
        expect(fetchMock).toHaveBeenCalledTimes(3);
    });
});
