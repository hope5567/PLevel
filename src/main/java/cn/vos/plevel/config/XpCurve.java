package cn.vos.plevel.config;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 经验曲线。把 formula / table / segments 三种配置模式统一成
 * {@link #xpToNext(int, int)} 一个入口，业务代码不需要关心用的是哪种模式。
 */
public final class XpCurve {

    public enum Mode { FORMULA, TABLE, SEGMENTS }

    public record Segment(int lo, int hi, Expression expr) {}

    private final Mode mode;
    private final Expression fallback;
    private final Map<Integer, Long> table;
    private final List<Segment> segments;

    public XpCurve(Mode mode, Expression fallback, Map<Integer, Long> table, List<Segment> segments) {
        this.mode = mode;
        this.fallback = fallback;
        this.table = table == null ? Collections.emptyMap() : Map.copyOf(table);
        this.segments = segments == null ? List.of() : List.copyOf(segments);
    }

    /** 从 level 升到 level+1 所需经验。已满级返回 0。 */
    public long xpToNext(int level, int maxLevel) {
        if (level >= maxLevel) {
            return 0L;
        }
        long value = switch (mode) {
            case FORMULA -> eval(fallback, level);
            case TABLE -> {
                Long fixed = table.get(level);
                yield fixed != null ? fixed : eval(fallback, level);
            }
            case SEGMENTS -> {
                long hit = Long.MIN_VALUE;
                for (Segment s : segments) {
                    if (level >= s.lo() && level <= s.hi()) {
                        hit = eval(s.expr(), level);
                        break;
                    }
                }
                yield hit != Long.MIN_VALUE ? hit : eval(fallback, level);
            }
        };
        // 一级至少 1 点经验，避免配置写成 0 导致 while 循环空转
        return Math.max(1L, value);
    }

    private static long eval(Expression expr, int level) {
        return (long) Math.ceil(expr.eval(level));
    }

    public Mode mode() {
        return mode;
    }
}
