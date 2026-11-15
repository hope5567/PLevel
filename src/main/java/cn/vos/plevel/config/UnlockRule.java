package cn.vos.plevel.config;

import java.util.List;

/**
 * 单个等级解锁档位。
 *
 * @param level    触发等级
 * @param once     每个玩家只执行一次
 * @param message  触发时的提示，空表示不提示
 * @param commands 以控制台身份执行的命令，支持 %player% %level% %uuid%
 */
public record UnlockRule(int level, boolean once, String message, List<String> commands) {
}
