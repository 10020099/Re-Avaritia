package committee.nova.mods.avaritia.ward.hold;

/**
 * 玩家点击窗口（ThreadLocal 深度计数）。
 *
 * <p>{@code AbstractContainerMenu.clicked} 是服务端处理玩家手工操作容器的<b>唯一</b>入口
 * （客户端预测也走同一方法）。窗口内的物品移动一律视为玩家亲手操作，防缴械必须放行；
 * 窗口之外的写入都是程序化行为——收缴、批量清空，正是要拦的对象。</p>
 *
 * <p>用深度计数而不是布尔值：拖拽/快捷合成会重入 clicked。窗口由
 * {@code HoldClickContextMixin} 在 HEAD / RETURN 处压栈弹栈，异常时由
 * {@link #reset()} 兜底（泄漏的深度会把防缴械静默关掉，必须防）。</p>
 */
public final class ClickContext {

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private ClickContext() {
    }

    public static void push() {
        DEPTH.get()[0]++;
    }

    public static void pop() {
        int[] depth = DEPTH.get();
        if (depth[0] > 0) {
            depth[0]--;
        }
    }

    public static boolean inPlayerClick() {
        return DEPTH.get()[0] > 0;
    }

    /** 防御性清零：跨维度 / 断线时兜底，避免窗口泄漏。 */
    public static void reset() {
        DEPTH.get()[0] = 0;
    }
}
