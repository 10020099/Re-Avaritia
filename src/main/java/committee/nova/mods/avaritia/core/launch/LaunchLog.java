package committee.nova.mods.avaritia.core.launch;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 启动早期（app classloader 环境）的日志门面。
 *
 * <p>launch 包里的类会被 app classloader 在模组加载前实例化，
 * 不能碰 {@code Const.LOGGER} 那条会间接引用游戏类的初始化链——
 * 这里直接用 log4j（启动器 classpath 自带）。全部方法吞异常：
 * 日志失败绝不能影响启动。</p>
 */
final class LaunchLog {

    private static final Logger LOGGER = LogManager.getLogger("Avaritia/Launch");

    private LaunchLog() {
    }

    static void info(String message, Object... args) {
        try {
            LOGGER.info(message, args);
        } catch (Throwable ignored) {
        }
    }

    static void warn(String message, Object... args) {
        try {
            LOGGER.warn(message, args);
        } catch (Throwable ignored) {
        }
    }

    static void error(String message, Throwable t) {
        try {
            LOGGER.error(message, t);
        } catch (Throwable ignored) {
        }
    }

    static void error(String message) {
        try {
            LOGGER.error(message);
        } catch (Throwable ignored) {
        }
    }
}
