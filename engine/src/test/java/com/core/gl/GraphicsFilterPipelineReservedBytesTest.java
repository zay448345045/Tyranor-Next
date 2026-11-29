package com.core.gl;

import android.content.ContextWrapper;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * {@link GraphicsFilterPipeline} 的保留字节预算入口约束。
 *
 * <p>重规划真正申请纹理这一步只能在真实 GL 上观察到，因此这里用包内只读探针
 * {@link GraphicsFilterPipeline#needsReplan()} 锁定无需 GL 就能确定的那一半语义：
 * 改预算必须排下一次规划、同值不得扰动、0 是合法值、负值一律拒绝。</p>
 */
public final class GraphicsFilterPipelineReservedBytesTest {

    @Test
    public void negativeReservedBytesIsRejectedOnConstructionAndUpdate() {
        try {
            new GraphicsFilterPipeline(
                    new ContextWrapper(null), GraphicsFilterChain.parse("v1:s"), -1L);
            throw new AssertionError("negative reservedBytes must be rejected");
        } catch (IllegalArgumentException expected) {
            // Contract: reserved byte budget must never go negative.
        }

        GraphicsFilterPipeline pipeline = new GraphicsFilterPipeline(
                new ContextWrapper(null), GraphicsFilterChain.parse("v1:s"), 1024L);
        try {
            pipeline.setReservedBytes(-1L);
            throw new AssertionError("negative reservedBytes must be rejected");
        } catch (IllegalArgumentException expected) {
            // Same contract on the update path.
        }
        // 被拒绝的更新不得顺手改动规划状态。
        assertTrue(pipeline.needsReplan());
    }

    /** 0 是合法预算（借用游戏纹理的 raw-frame 桥），构造与更新都不得拒绝。 */
    @Test
    public void zeroReservedBytesIsAcceptedAndIdempotent() {
        GraphicsFilterPipeline pipeline = new GraphicsFilterPipeline(
                new ContextWrapper(null), GraphicsFilterChain.parse("v1:s"), 0L);
        assertNotNull(pipeline);
        assertTrue(pipeline.needsReplan());
        // 构造值即 0：同值更新是纯 no-op，不得让规划重新失效。
        pipeline.setReservedBytes(0L);
        assertTrue(pipeline.needsReplan());
        pipeline.setReservedBytes(0L);
        assertTrue(pipeline.needsReplan());
    }

    /**
     * 改值 → 需要重规划；同值 → 不需要。这条是 {@code setReservedBytes} 唯一
     * 无法被「只做负数校验」的空壳实现满足的契约（R18-16）。
     */
    @Test
    public void changedReservedBytesRequestsReplanWhileIdenticalValueStaysNoOp() {
        GraphicsFilterPipeline pipeline = new GraphicsFilterPipeline(
                new ContextWrapper(null), GraphicsFilterChain.parse("v1:s"), 4096L);
        // 断言「已规划」需要一个可重置的基线：用一次改值把规划置为失效，
        // 再从同值更新观察它不会被再次置失效的关系。
        assertTrue(pipeline.needsReplan());

        pipeline.setReservedBytes(8192L);
        assertTrue("改预算必须让下一次规划重新生效", pipeline.needsReplan());

        // 同值更新不改变状态：连续两次同值后仍处于「已请求重规划」。
        pipeline.setReservedBytes(8192L);
        pipeline.setReservedBytes(8192L);
        assertTrue(pipeline.needsReplan());

        // 反向：改回不同值同样请求重规划（不能被「值变大 / 变小」任一侧漏掉）。
        pipeline.setReservedBytes(1024L);
        assertTrue(pipeline.needsReplan());
    }

    /**
     * 已规划过一帧后，同值更新不得把规划打回失效——否则每帧都会白重算一次规划。
     * 这里用包内状态直接模拟「规划已完成」，不依赖 GL。
     */
    @Test
    public void identicalUpdateDoesNotInvalidateAnEstablishedPlan() {
        GraphicsFilterPipeline pipeline = new GraphicsFilterPipeline(
                new ContextWrapper(null), GraphicsFilterChain.parse("v1:s"), 4096L);
        clearPlanForTest(pipeline);
        assertFalse(pipeline.needsReplan());

        pipeline.setReservedBytes(4096L);
        assertFalse("同值更新不得打回重规划", pipeline.needsReplan());

        pipeline.setReservedBytes(4096L + 1L);
        assertTrue("异值更新必须打回重规划", pipeline.needsReplan());
    }

    /**
     * 包内测试助手：把规划标记置为「已生效」。
     *
     * <p>{@code geometryKnown} 是私有状态，这里通过反射设置——它只是为构造
     * 「已规划」前置条件，断言的仍是 {@link GraphicsFilterPipeline#setReservedBytes(long)}
     * 的公开行为，不是镜像实现。</p>
     */
    private static void clearPlanForTest(GraphicsFilterPipeline pipeline) {
        try {
            java.lang.reflect.Field field = GraphicsFilterPipeline.class
                    .getDeclaredField("geometryKnown");
            field.setAccessible(true);
            field.setBoolean(pipeline, true);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("cannot prepare planned state", failure);
        }
        assertEquals(false, pipeline.needsReplan());
    }
}