package com.core.games;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * UI ↔ GL worker 帧交接（{@link FramebufferGraphicsProxy.FrameMailbox}）在同步 / 排队投递器下的行为回归：
 * 生产路径 {@code acquireSlot} 绝不在生产线程分配，投递 latest-wins 且只排一个 consume，门关与投递被拒都不留永久在途态。
 */
public final class FramebufferFrameMailboxTest {

    /** 排队投递器：收集任务，由测试在"GL worker 时隙"里手动执行，用来观察投递次数。 */
    private static final class QueuedPoster implements FramebufferGraphicsProxy.FrameMailbox.Poster {
        final Deque<Runnable> tasks = new ArrayDeque<>();
        @Override public boolean post(Runnable task) { tasks.add(task); return true; }
        int runAll() {
            int run = 0;
            while (!tasks.isEmpty()) { tasks.poll().run(); run++; }
            return run;
        }
    }

    /** 同步投递器：任务在投递线程上立刻执行（单线程 JVM 回归里的 GL worker 等价物）。 */
    private static final class InlinePoster implements FramebufferGraphicsProxy.FrameMailbox.Poster {
        @Override public boolean post(Runnable task) { task.run(); return true; }
    }

    /** 记录型 sink：按生产语义在上传完成后归还槽位。 */
    private static final class RecordingSink implements FramebufferGraphicsProxy.FrameMailbox.Sink {
        final List<FramebufferGraphicsProxy.PendingFrame> frames = new ArrayList<>();
        /** 每帧呈现时刻的首个 int 快照（槽位复用后 frames 里的 data 内容会被覆盖）。 */
        final List<Integer> firstInts = new ArrayList<>();
        final FramebufferGraphicsProxy.FrameSlotPool pool;
        RecordingSink(FramebufferGraphicsProxy.FrameSlotPool pool) { this.pool = pool; }
        @Override public void draw(FramebufferGraphicsProxy.PendingFrame frame) {
            // 槽位在 draw 返回后即被归还复用，内容必须在呈现时快照，不能事后回读。
            firstInts.add(frame.data.getInt(0));
            frames.add(frame);
            pool.recycle(frame.slot);
        }
    }

    private static FramebufferGraphicsProxy.FrameSlotPool countingPool(AtomicInteger allocations) {
        return new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            allocations.incrementAndGet();
            return ByteBuffer.allocateDirect(size);
        });
    }

    @Test
    public void acquireSlotNeverAllocatesOnTheProducerThreadAndWarmsOnlyThroughThePoster() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        QueuedPoster worker = new QueuedPoster();
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, worker, frame -> { }, () -> true);

        // 首次出现尺寸：生产线程零分配，只向 worker 投递一次预热。
        assertNull(mailbox.acquireSlot(640, 480));
        assertEquals(0, allocations.get());
        assertEquals(1, worker.tasks.size());

        worker.runAll();
        assertEquals(1, allocations.get());

        FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(640, 480);
        assertNotNull(slot);
        assertEquals(1, allocations.get());

        // 未填充的槽位原样归还：不投递、不分配，下一次取槽命中同一缓冲。
        mailbox.abandonSlot(slot);
        mailbox.abandonSlot(null);
        FramebufferGraphicsProxy.Slot reused = mailbox.acquireSlot(640, 480);
        assertNotNull(reused);
        assertSame(slot.buffer, reused.buffer);
        assertEquals(1, allocations.get());

        // 无效尺寸：既不分配也不投递预热。
        assertNull(mailbox.acquireSlot(0, 480));
        assertNull(mailbox.acquireSlot(640, -1));
        assertNull(mailbox.acquireSlot(8192, 8192));
        assertTrue(worker.tasks.isEmpty());
        assertEquals(1, allocations.get());
    }

    @Test
    public void submitFrameIsLatestWinsDisplacedFramesRecycleAndOnlyOneConsumeIsQueued() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        QueuedPoster worker = new QueuedPoster();
        RecordingSink sink = new RecordingSink(pool);
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, worker, sink, () -> true);

        // 预热两块缓冲：第一块在途后，第二次取槽让 worker 补第二块。
        mailbox.acquireSlot(640, 480);
        worker.runAll();
        FramebufferGraphicsProxy.Slot a = mailbox.acquireSlot(640, 480);
        assertNotNull(a);
        assertNull(mailbox.acquireSlot(640, 480));
        worker.runAll();
        assertEquals(2, allocations.get());

        FramebufferGraphicsProxy.Slot b = mailbox.acquireSlot(640, 480);
        assertNotNull(b);
        assertNotSame(a.buffer, b.buffer);

        a.buffer.putInt(0, 0x41);
        b.buffer.putInt(0, 0x42);
        mailbox.submitFrame(a, 640, 480);
        assertEquals(1, worker.tasks.size());
        // B 紧随 A 投递：挤掉 A（立即归还），但不再排第二个 consume。
        mailbox.submitFrame(b, 640, 480);
        assertEquals(1, worker.tasks.size());

        worker.runAll();
        assertEquals(1, sink.frames.size());
        assertEquals(640, sink.frames.get(0).width);
        assertEquals(480, sink.frames.get(0).height);
        assertSame(b.buffer, sink.frames.get(0).data);
        assertEquals(0x42, sink.frames.get(0).data.getInt(0));

        // 被挤掉的 A 与已呈现的 B 都已归还：两次取槽都命中且不触发新分配、不再投递。
        FramebufferGraphicsProxy.Slot a2 = mailbox.acquireSlot(640, 480);
        FramebufferGraphicsProxy.Slot b2 = mailbox.acquireSlot(640, 480);
        assertNotNull(a2);
        assertNotNull(b2);
        assertSame(a.buffer, a2.buffer);
        assertSame(b.buffer, b2.buffer);
        assertEquals(2, allocations.get());
        assertTrue(worker.tasks.isEmpty());
    }

    @Test
    public void closedGateRejectsAcquireAndSubmitWithoutPosting() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        AtomicBoolean accepting = new AtomicBoolean(true);
        QueuedPoster worker = new QueuedPoster();
        RecordingSink sink = new RecordingSink(pool);
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, worker, sink, accepting::get);

        assertNull(mailbox.acquireSlot(640, 480));
        worker.runAll();
        FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(640, 480);
        assertNotNull(slot);

        accepting.set(false);
        assertNull(mailbox.acquireSlot(640, 480));
        mailbox.submitFrame(slot, 640, 480); // 门关：直接归还，不投递。
        assertTrue(worker.tasks.isEmpty());
        assertTrue(sink.frames.isEmpty());

        // 门重开：已归还的槽位可复用。
        accepting.set(true);
        FramebufferGraphicsProxy.Slot reused = mailbox.acquireSlot(640, 480);
        assertNotNull(reused);
        assertSame(slot.buffer, reused.buffer);
        assertEquals(1, allocations.get());
    }

    @Test
    public void rejectedPostsReleaseTheirLatchesSoLaterFramesAreNotStarved() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        AtomicBoolean workerGone = new AtomicBoolean(true);
        AtomicInteger posts = new AtomicInteger();
        // worker 已退出时 post 返回 false；之后 worker 恢复接受任务。
        FramebufferGraphicsProxy.FrameMailbox.Poster poster = task -> {
            posts.incrementAndGet();
            if (workerGone.get()) return false;
            task.run();
            return true;
        };
        RecordingSink sink = new RecordingSink(pool);
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, poster, sink, () -> true);

        assertNull(mailbox.acquireSlot(640, 480));
        assertEquals(1, posts.get());
        assertEquals(0, allocations.get());

        // 预热被拒后 warmInFlight 必须自愈：下一次取槽再次投递并（这次）完成分配。
        workerGone.set(false);
        assertNull(mailbox.acquireSlot(640, 480));
        assertEquals(2, posts.get());
        assertEquals(1, allocations.get());

        FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(640, 480);
        assertNotNull(slot);
        slot.buffer.putInt(0, 111);
        workerGone.set(true);
        mailbox.submitFrame(slot, 640, 480); // consume 被拒：帧滞留在 pending，consumeQueued 必须复位。
        assertEquals(3, posts.get());
        assertTrue(sink.frames.isEmpty());

        workerGone.set(false);
        // 改为获取第二个槽位并提交新像素值：验证新帧挤掉旧 pending 并只排一次消费、旧槽位随后可重新获取。
        assertNull(mailbox.acquireSlot(640, 480)); // 触发并完成第二块缓冲预热
        assertEquals(4, posts.get());
        FramebufferGraphicsProxy.Slot slot2 = mailbox.acquireSlot(640, 480);
        assertNotNull(slot2);
        assertNotSame(slot.buffer, slot2.buffer);
        slot2.buffer.putInt(0, 222);

        mailbox.submitFrame(slot2, 640, 480);
        assertEquals(5, posts.get());
        assertEquals(1, sink.frames.size());
        assertEquals(222, sink.firstInts.get(0).intValue());
        assertSame(slot2.buffer, sink.frames.get(0).data);

        // 两块槽位均已被回收，再次连续取槽应分别取回，不再分配。
        FramebufferGraphicsProxy.Slot a = mailbox.acquireSlot(640, 480);
        FramebufferGraphicsProxy.Slot b = mailbox.acquireSlot(640, 480);
        assertNotNull(a);
        assertNotNull(b);
        assertNotSame(a.buffer, b.buffer);
        assertEquals(2, allocations.get());
    }

    /** 跨尺寸连续 A -> B -> C 只保留单一待执行预热任务，并直奔最新目标尺寸 C。 */
    @Test
    public void pendingWarmAcrossResizesCoalescesToLatestTarget() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        QueuedPoster worker = new QueuedPoster();
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, worker, frame -> { }, () -> true);

        assertNull(mailbox.acquireSlot(320, 240));
        assertNull(mailbox.acquireSlot(640, 480));
        assertNull(mailbox.acquireSlot(800, 600));
        assertEquals(1, worker.tasks.size());
        assertEquals(0, allocations.get());

        worker.runAll();
        assertEquals(1, allocations.get());
        assertNotNull(mailbox.acquireSlot(800, 600));
        assertNull(mailbox.acquireSlot(320, 240));
    }

    /** 预热 OOM 建立同尺寸闩锁后不再逐帧投递；回前台的 resetOomLatch 直达池，放行下一次预热。 */
    @Test
    public void resetOomLatchReachesThePoolAndUnlatchesWarm() {
        AtomicInteger allocations = new AtomicInteger();
        AtomicInteger posts = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = new FramebufferGraphicsProxy.FrameSlotPool(size -> {
            if (allocations.incrementAndGet() == 1) throw new OutOfMemoryError("simulated transient OOM");
            return ByteBuffer.allocateDirect(size);
        });
        FramebufferGraphicsProxy.FrameMailbox mailbox = new FramebufferGraphicsProxy.FrameMailbox(
                pool, task -> { posts.incrementAndGet(); task.run(); return true; }, frame -> { }, () -> true);

        assertNull(mailbox.acquireSlot(640, 480));
        assertEquals(1, posts.get());
        assertNull(mailbox.acquireSlot(640, 480)); // 闩锁期间不再逐帧重试
        assertEquals(1, posts.get());
        assertEquals(1, allocations.get());

        mailbox.resetOomLatch();
        assertNull(mailbox.acquireSlot(640, 480)); // 放行 → 投递并完成分配
        assertEquals(2, posts.get());
        assertEquals(2, allocations.get());
        assertNotNull(mailbox.acquireSlot(640, 480));
        assertEquals(2, allocations.get());
    }

    @Test
    public void inlinePosterDeliversEveryFrameExactlyOnceInOrderAndRecyclesSynchronously() {
        AtomicInteger allocations = new AtomicInteger();
        FramebufferGraphicsProxy.FrameSlotPool pool = countingPool(allocations);
        RecordingSink sink = new RecordingSink(pool);
        FramebufferGraphicsProxy.FrameMailbox mailbox =
                new FramebufferGraphicsProxy.FrameMailbox(pool, new InlinePoster(), sink, () -> true);

        assertNull(mailbox.acquireSlot(320, 240)); // 触发同步预热
        assertEquals(1, allocations.get());

        for (int i = 0; i < 10; i++) {
            FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(320, 240);
            assertNotNull(slot);
            slot.buffer.putInt(0, i);
            mailbox.submitFrame(slot, 320, 240);
        }
        assertEquals(10, sink.frames.size());
        for (int i = 0; i < 10; i++) assertEquals(i, sink.firstInts.get(i).intValue());
        // 每帧同步呈现并归还：全程只需一块缓冲。
        assertEquals(1, allocations.get());
    }

    @Test
    public void concurrentProducersThroughInlinePosterNeverShareABuffer() throws Exception {
        FramebufferGraphicsProxy.FrameSlotPool pool =
                new FramebufferGraphicsProxy.FrameSlotPool(ByteBuffer::allocateDirect);
        AtomicInteger drawn = new AtomicInteger();
        FramebufferGraphicsProxy.FrameMailbox mailbox = new FramebufferGraphicsProxy.FrameMailbox(
                pool, new InlinePoster(), frame -> { drawn.incrementAndGet(); pool.recycle(frame.slot); }, () -> true);
        // 并发启动前显式预热并归还三个槽位，使最终三槽回收断言不依赖线程调度或同步消费交错。
        FramebufferGraphicsProxy.Slot p0 = prewarmAndAcquire(mailbox, 320, 240);
        FramebufferGraphicsProxy.Slot p1 = prewarmAndAcquire(mailbox, 320, 240);
        FramebufferGraphicsProxy.Slot p2 = prewarmAndAcquire(mailbox, 320, 240);
        mailbox.abandonSlot(p0);
        mailbox.abandonSlot(p1);
        mailbox.abandonSlot(p2);

        int threads = 6;
        int rounds = 200;
        Set<ByteBuffer> active = Collections.synchronizedSet(
                Collections.newSetFromMap(new IdentityHashMap<>()));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(320, 240);
                        if (slot == null) continue;
                        if (!active.add(slot.buffer)) {
                            throw new AssertionError("Duplicate buffer acquired concurrently");
                        }
                        try {
                            Thread.yield();
                        } finally {
                            active.remove(slot.buffer);
                            mailbox.submitFrame(slot, 320, 240);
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
        assertTrue(drawn.get() > 0);

        // 同步投递下所有帧都已呈现/归还：恰好三块缓冲可取，第四块为 null（latest-wins 可丢帧，故不比较计数）。
        FramebufferGraphicsProxy.Slot s0 = mailbox.acquireSlot(320, 240);
        FramebufferGraphicsProxy.Slot s1 = mailbox.acquireSlot(320, 240);
        FramebufferGraphicsProxy.Slot s2 = mailbox.acquireSlot(320, 240);
        assertNotNull(s0);
        assertNotNull(s1);
        assertNotNull(s2);
        assertNull(mailbox.acquireSlot(320, 240));
    }

    private static FramebufferGraphicsProxy.Slot prewarmAndAcquire(
            FramebufferGraphicsProxy.FrameMailbox mailbox, int width, int height) {
        FramebufferGraphicsProxy.Slot slot = mailbox.acquireSlot(width, height);
        if (slot == null) {
            slot = mailbox.acquireSlot(width, height);
        }
        assertNotNull(slot);
        return slot;
    }
}
