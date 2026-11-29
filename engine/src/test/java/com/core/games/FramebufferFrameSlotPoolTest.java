package com.core.games;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** 帧池在暂态 OOM 闩锁与回收复用下的行为回归。 */
public final class FramebufferFrameSlotPoolTest {

    @Test
    public void transientOomLatchesNewAllocationsWhileReusingIdleSameSizeSlots() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            int call = allocations.incrementAndGet();
            if (call == 2) throw new OutOfMemoryError("simulated transient OOM");
            return ByteBuffer.allocateDirect(size);
        });

        FramebufferGraphicsProxy.Slot first = pool.acquire(320, 240);
        assertNotNull(first);
        assertEquals(1, allocations.get());

        // 第二槽分配触发 OOM 并建立 320x240 闩锁；第一槽仍在途时同尺寸获取返回 null。
        assertNull(pool.acquire(320, 240));
        assertEquals(2, allocations.get());
        assertNull(pool.acquire(320, 240));
        assertEquals(2, allocations.get());

        // 归还第一槽后，即使 320x240 仍处于 OOM 闩锁下，也必须优先复用已分配同尺寸空闲槽位且不触发新分配。
        pool.recycle(0);
        FramebufferGraphicsProxy.Slot reused = pool.acquire(320, 240);
        assertNotNull(reused);
        assertSame(first.buffer, reused.buffer);
        assertEquals(2, allocations.get());
    }

    @Test
    public void oomLatchResetsOnSizeChangeAndExplicitReset() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            int call = allocations.incrementAndGet();
            if (call == 1) throw new OutOfMemoryError("simulated OOM");
            return ByteBuffer.allocateDirect(size);
        });

        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());
        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());

        // 尺寸变化放行新分配。
        FramebufferGraphicsProxy.Slot resized = pool.acquire(800, 600);
        assertNotNull(resized);
        assertEquals(2, allocations.get());
        pool.recycle(0);

        // 重置闩锁后允许重试同一尺寸，且会替换旧尺寸缓冲区。
        pool.resetOomLatch();
        FramebufferGraphicsProxy.Slot retried = pool.acquire(640, 480);
        assertNotNull(retried);
        assertNotSame(resized.buffer, retried.buffer);
        assertEquals(3, allocations.get());
    }

    /** A → B → A 尺寸切换期间观察到有效尺寸变化，即使未调用 resetOomLatch 也应清除旧 A 的 OOM 闩锁。 */
    @Test
    public void validSizeChangeClearsPreviousOomLatchAcrossABASequenceWithoutReset() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            int call = allocations.incrementAndGet();
            if (call == 1) throw new OutOfMemoryError("simulated OOM on A");
            return ByteBuffer.allocateDirect(size);
        });

        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());
        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());

        FramebufferGraphicsProxy.Slot slotB = pool.acquire(800, 600);
        assertNotNull(slotB);
        assertEquals(2, allocations.get());
        pool.recycle(0);

        // 切回 640x480 时不调用 resetOomLatch()，也应重新尝试分配。
        FramebufferGraphicsProxy.Slot slotA = pool.acquire(640, 480);
        assertNotNull(slotA);
        assertEquals(3, allocations.get());
    }

    @Test
    public void acquireReturnsNullUntilWarmCompletesAndThenReusesWithoutAllocating() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            return ByteBuffer.allocateDirect(size);
        });

        // UI 线程侧：池里还没有同尺寸缓冲 → 只登记预热，不在这里分配。
        assertNull(pool.tryAcquire(640, 480));
        assertEquals(0, allocations.get());
        assertTrue(pool.beginWarm(640, 480));
        // 同一尺寸的重复请求被合并（同一时刻只有一个预热在途）。
        assertFalse(pool.beginWarm(640, 480));

        // GL worker 侧完成分配；此后 UI 立即能命中，不再触发新分配。
        pool.warm(640, 480);
        pool.endWarm();
        assertEquals(1, allocations.get());

        FramebufferGraphicsProxy.Slot first = pool.tryAcquire(640, 480);
        assertNotNull(first);
        assertEquals(1, allocations.get());

        // 归还后同尺寸再次命中同一缓冲。
        pool.recycle(0);
        FramebufferGraphicsProxy.Slot reused = pool.tryAcquire(640, 480);
        assertNotNull(reused);
        assertSame(first.buffer, reused.buffer);
        assertEquals(1, allocations.get());
    }

    /** 预热不是逐帧重试：同尺寸 OOM 闩锁期间不再投递预热。 */
    @Test
    public void warmLatchesOnOomAndDoesNotRetrySameSize() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            throw new OutOfMemoryError("simulated OOM");
        });

        assertTrue(pool.beginWarm(320, 240));
        pool.warm(320, 240);
        pool.endWarm();
        assertEquals(1, allocations.get());

        assertFalse(pool.beginWarm(320, 240));
        pool.warm(320, 240);
        assertEquals(1, allocations.get());
        assertNull(pool.tryAcquire(320, 240));
    }

    @Test
    public void invalidOrOverBudgetSizesAreRejectedWithoutAllocating() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            return ByteBuffer.allocateDirect(size);
        });

        assertNull(pool.acquire(0, 480));
        assertNull(pool.acquire(640, -1));
        assertNull(pool.acquire(8192, 8192));
        assertEquals(0, allocations.get());
    }

    @Test
    public void allSlotsInFlightReturnsNullUntilRecycled() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            return ByteBuffer.allocateDirect(size);
        });

        FramebufferGraphicsProxy.Slot s0 = pool.acquire(320, 240);
        FramebufferGraphicsProxy.Slot s1 = pool.acquire(320, 240);
        FramebufferGraphicsProxy.Slot s2 = pool.acquire(320, 240);
        assertNotNull(s0);
        assertNotNull(s1);
        assertNotNull(s2);
        assertEquals(3, allocations.get());

        // 3 个槽位全部在途时第 4 次 acquire 返回 null 且不触发新分配。
        assertNull(pool.acquire(320, 240));
        assertEquals(3, allocations.get());

        // 归还其中一槽后可再次获取并复用既有缓冲，不增加分配计数。
        pool.recycle(1);
        FramebufferGraphicsProxy.Slot reused = pool.acquire(320, 240);
        assertNotNull(reused);
        assertSame(s1.buffer, reused.buffer);
        assertEquals(3, allocations.get());
    }

    @Test
    public void concurrentAcquireAndRecycleMaintainsUniqueInFlightBuffers() throws Exception {
        FramebufferGraphicsProxy.FrameSlotPool pool =
                new FramebufferGraphicsProxy.FrameSlotPool(ByteBuffer::allocateDirect);
        int threads = 6;
        int rounds = 50;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(threads);
        java.util.Set<ByteBuffer> activeBuffers = java.util.Collections.synchronizedSet(
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();

        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        FramebufferGraphicsProxy.Slot slot = pool.acquire(320, 240);
                        if (slot == null) continue;
                        if (!activeBuffers.add(slot.buffer)) {
                            throw new AssertionError("Duplicate buffer acquired concurrently");
                        }
                        try {
                            java.lang.Thread.yield();
                        } finally {
                            activeBuffers.remove(slot.buffer);
                            java.lang.reflect.Field indexField = FramebufferGraphicsProxy.Slot.class.getDeclaredField("index");
                            indexField.setAccessible(true);
                            pool.recycle(indexField.getInt(slot));
                        }
                    }
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        done.await();
        assertNull(failure.get());
    }
}
