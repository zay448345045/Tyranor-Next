package com.core.games;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
        assertTrue(pool.requestWarm(640, 480));
        // 同一尺寸（及不同尺寸）的重复请求被合并（同一时刻只有一个预热任务在途）。
        assertFalse(pool.requestWarm(640, 480));

        // GL worker 侧取出最新目标完成分配，并在无后续目标时解除在途标志；此后 UI 立即能命中。
        int[] target = pool.takePendingWarm();
        assertNotNull(target);
        assertEquals(640, target[0]);
        assertEquals(480, target[1]);
        pool.warm(target[0], target[1]);
        assertNull(pool.takePendingWarm());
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

        assertTrue(pool.requestWarm(320, 240));
        int[] target = pool.takePendingWarm();
        assertNotNull(target);
        pool.warm(target[0], target[1]);
        assertNull(pool.takePendingWarm());
        assertEquals(1, allocations.get());

        assertFalse(pool.requestWarm(320, 240));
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

    /**
     * 先确认两个线程真正同时持有同一尺寸的两个不同槽位（并发所有权），再跑高并发压测；
     * 避免所有 {@code acquire} 返回 {@code null} 或串行复用时仍误通过。
     */
    @Test
    public void concurrentAcquireAndRecycleMaintainsUniqueInFlightBuffers() throws Exception {
        FramebufferGraphicsProxy.FrameSlotPool pool =
                new FramebufferGraphicsProxy.FrameSlotPool(ByteBuffer::allocateDirect);
        CountDownLatch t1Holding = new CountDownLatch(1);
        CountDownLatch t2Acquired = new CountDownLatch(1);
        AtomicReference<FramebufferGraphicsProxy.Slot> held1 = new AtomicReference<>();
        AtomicReference<FramebufferGraphicsProxy.Slot> held2 = new AtomicReference<>();
        AtomicReference<Throwable> overlapError = new AtomicReference<>();

        Thread first = new Thread(() -> {
            try {
                FramebufferGraphicsProxy.Slot s1 = pool.acquire(320, 240);
                held1.set(s1);
                t1Holding.countDown();
                assertTrue(t2Acquired.await(5, java.util.concurrent.TimeUnit.SECONDS));
            } catch (Throwable error) {
                overlapError.compareAndSet(null, error);
            } finally {
                if (held1.get() != null) pool.recycle(slotIndex(held1.get()));
            }
        });
        Thread second = new Thread(() -> {
            try {
                assertTrue(t1Holding.await(5, java.util.concurrent.TimeUnit.SECONDS));
                FramebufferGraphicsProxy.Slot s2 = pool.acquire(320, 240);
                held2.set(s2);
                t2Acquired.countDown();
            } catch (Throwable error) {
                overlapError.compareAndSet(null, error);
            } finally {
                if (held2.get() != null) pool.recycle(slotIndex(held2.get()));
            }
        });
        first.start();
        second.start();
        first.join(5000);
        second.join(5000);
        assertNull(overlapError.get());
        assertNotNull(held1.get());
        assertNotNull(held2.get());
        assertNotSame(held1.get().buffer, held2.get().buffer);

        int threads = 6;
        int rounds = 50;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger acquired = new AtomicInteger();
        java.util.Set<ByteBuffer> activeBuffers = java.util.Collections.synchronizedSet(
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        FramebufferGraphicsProxy.Slot slot = pool.acquire(320, 240);
                        if (slot == null) continue;
                        acquired.incrementAndGet();
                        if (!activeBuffers.add(slot.buffer)) {
                            throw new AssertionError("Duplicate buffer acquired concurrently");
                        }
                        try {
                            Thread.yield();
                        } finally {
                            activeBuffers.remove(slot.buffer);
                            pool.recycle(slotIndex(slot));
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
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertNull(failure.get());
        assertTrue(acquired.get() > 0);
    }

    /** 复用已分配的 B 槽（未触发 reserveWarmSlot）时也必须先清除 A 的 OOM 闩锁，切回 A 才恢复预热。 */
    @Test
    public void reusingExistingOtherSizeSlotClearsPriorOomLatch() {
        AtomicInteger attemptsForA = new AtomicInteger();
        int bBytes = 320 * 240 * 4;
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            if (size != bBytes && attemptsForA.incrementAndGet() == 1) {
                throw new OutOfMemoryError("transient OOM for A");
            }
            return ByteBuffer.allocateDirect(size);
        });

        FramebufferGraphicsProxy.Slot bSlot = pool.acquire(320, 240);
        assertNotNull(bSlot);
        // A 在 B 仍在途时预热遇到 OOM 并闩锁；连续再试 A 保持被拒。
        assertNull(pool.acquire(640, 480));
        assertNull(pool.acquire(640, 480));
        assertEquals(1, attemptsForA.get());

        // B 归还后由 tryAcquire 直接复用（不走 reserveWarmSlot），应清除 A 的旧闩锁。
        pool.recycle(slotIndex(bSlot));
        assertNotNull(pool.tryAcquire(320, 240));
        assertNotNull(pool.acquire(640, 480));
        assertEquals(2, attemptsForA.get());
    }

    /**
     * 退后台发起的预热在 onResume 复位之后才失败：只能清理槽位，不得重新建立同尺寸闩锁。
     *
     * <p>这里用两个线程复现真实时序——分配器在 {@code allocateDirect} 处阻塞，主线程在这段
     * 区间内调用 {@link FramebufferGraphicsProxy.FrameSlotPool#resetOomLatch()}，随后放行让
     * 旧分配以 OOM 收场。</p>
     */
    @Test
    public void staleWarmFailureAfterResetDoesNotRelatchAndLeavesSlotReusable() throws Exception {
        CountDownLatch allocationStarted = new CountDownLatch(1);
        CountDownLatch allowFailure = new CountDownLatch(1);
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            int call = allocations.incrementAndGet();
            if (call == 1) {
                allocationStarted.countDown();
                try {
                    assertTrue(allowFailure.await(5, java.util.concurrent.TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new OutOfMemoryError("stale foreground-session OOM");
            }
            return ByteBuffer.allocateDirect(size);
        });

        Thread staleWarm = new Thread(() -> pool.warm(640, 480), "stale-warm");
        staleWarm.start();
        assertTrue(allocationStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));

        // 回前台：清闩锁并推进复位代次，此时旧分配仍在锁外执行。
        pool.resetOomLatch();
        allowFailure.countDown();
        staleWarm.join(5000);
        assertFalse(staleWarm.isAlive());

        // 旧代次失败不得建立闩锁：同尺寸仍可再次登记预热，槽位也未卡在预热中。
        assertTrue("旧代次失败不得重新建立同尺寸闩锁", pool.requestWarm(640, 480));
        FramebufferGraphicsProxy.Slot slot = pool.acquire(640, 480);
        assertNotNull("旧代次失败后槽位必须可重新分配", slot);
        assertEquals(2, allocations.get());
        pool.recycle(slotIndex(slot));
    }

    /** 当前代次的失败仍须建立闩锁，阻止同尺寸逐帧重试。 */
    @Test
    public void currentGenerationFailureStillLatches() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            throw new OutOfMemoryError("current-generation OOM");
        });

        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());
        assertNull(pool.acquire(640, 480));
        assertEquals(1, allocations.get());
        // 复位后推进代次，闩锁解除但旧槽位不残留。
        pool.resetOomLatch();
        assertNull(pool.acquire(640, 480));
        assertEquals(2, allocations.get());
    }

    private static int slotIndex(FramebufferGraphicsProxy.Slot slot) {
        try {
            java.lang.reflect.Field indexField = FramebufferGraphicsProxy.Slot.class.getDeclaredField("index");
            indexField.setAccessible(true);
            return indexField.getInt(slot);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
