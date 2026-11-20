package cn.vos.plevel.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 无依赖的算术表达式求值器，供经验曲线与怪物等级使用。
 *
 * 支持：+ - * / % ^ ( )，变量 level / world_level，
 * 函数 floor ceil round abs sqrt min max pow。
 *
 * 之所以自己写而不是引入 exp4j，是因为服务器 libraries 里没有现成的表达式库，
 * 为一个公式拖进第三方依赖不划算。
 *
 * 线程安全：词法结果在构造时算好并不可变，每次 eval 都新建一个解析器实例，
 * 解析游标不落在共享对象上。因此 PAPI 的异步 onRequest 与主线程同时
 * 读同一个 XpCurve 也不会互相踩游标。
 *
 * 变量用两个 double 直接携带而不是 Map，是为了让怪物生成这种高频路径
 * 不产生任何临时对象。
 */
public final class Expression {

    private enum Type { NUM, IDENT, OP, LP, RP, COMMA, END }

    private record Tok(Type type, double num, String name) {}

    private final String source;
    private final List<Tok> toks;

    public Expression(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("表达式不能为空");
        }
        this.source = source;
        this.toks = List.copyOf(lex(source));
    }

    public String source() {
        return source;
    }

    /** 以指定等级为变量求值。可并发调用。 */
    public double eval(double level) {
        return evalInternal(level, 0.0);
    }

    /**
     * 带世界等级的求值。怪物等级区间公式需要同时读玩家等级与世界等级。
     */
    public double eval(double level, double worldLevel) {
        return evalInternal(level, worldLevel);
    }

    private double evalInternal(double level, double worldLevel) {
        Parser parser = new Parser(toks, source, level, worldLevel);
        double value = parser.parseExpr();
        if (parser.peek().type() != Type.END) {
            throw new IllegalArgumentException("表达式末尾有多余内容：" + source);
        }
        return value;
    }

    // ---------------- 词法 ----------------

    private static List<Tok> lex(String s) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (Character.isDigit(c) || c == '.') {
                int start = i;
                while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                    i++;
                }
                out.add(new Tok(Type.NUM, Double.parseDouble(s.substring(start, i)), null));
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
                out.add(new Tok(Type.IDENT, 0, s.substring(start, i).toLowerCase(Locale.ROOT)));
                continue;
            }
            switch (c) {
                case '+', '-', '*', '/', '%', '^' -> out.add(new Tok(Type.OP, 0, String.valueOf(c)));
                case '(' -> out.add(new Tok(Type.LP, 0, null));
                case ')' -> out.add(new Tok(Type.RP, 0, null));
                case ',' -> out.add(new Tok(Type.COMMA, 0, null));
                default -> throw new IllegalArgumentException("表达式中出现非法字符：" + c + "（" + s + "）");
            }
            i++;
        }
        out.add(new Tok(Type.END, 0, null));
        return out;
    }

    // ---------------- 语法 ----------------

    /** 单次求值的解析器。生命周期只覆盖一次 eval，游标是私有字段。 */
    private static final class Parser {

        private final List<Tok> toks;
        private final String source;
        private final double level;
        private final double worldLevel;
        private int pos;

        private Parser(List<Tok> toks, String source, double level, double worldLevel) {
            this.toks = toks;
            this.source = source;
            this.level = level;
            this.worldLevel = worldLevel;
        }

        private Tok peek() {
            return toks.get(pos);
        }

        private Tok next() {
            return toks.get(pos++);
        }

        private double variable(String name) {
            return switch (name) {
                case "level" -> level;
                case "world_level" -> worldLevel;
                default -> throw new IllegalArgumentException(
                        "未知变量：" + name + "（只支持 level / world_level）");
            };
        }

        private double parseExpr() {
            double v = parseTerm();
            while (true) {
                Tok t = peek();
                if (t.type() == Type.OP && ("+".equals(t.name()) || "-".equals(t.name()))) {
                    next();
                    double r = parseTerm();
                    v = "+".equals(t.name()) ? v + r : v - r;
                } else {
                    return v;
                }
            }
        }

        private double parseTerm() {
            double v = parseUnary();
            while (true) {
                Tok t = peek();
                if (t.type() == Type.OP && ("*".equals(t.name()) || "/".equals(t.name()) || "%".equals(t.name()))) {
                    next();
                    double r = parseUnary();
                    v = switch (t.name()) {
                        case "*" -> v * r;
                        case "/" -> {
                            if (r == 0) {
                                throw new ArithmeticException("表达式中出现除以零：" + source);
                            }
                            yield v / r;
                        }
                        default -> {
                            if (r == 0) {
                                throw new ArithmeticException("表达式中出现取模零：" + source);
                            }
                            yield v % r;
                        }
                    };
                } else {
                    return v;
                }
            }
        }

        private double parseUnary() {
            Tok t = peek();
            if (t.type() == Type.OP) {
                if ("-".equals(t.name())) {
                    next();
                    return -parseUnary();
                }
                if ("+".equals(t.name())) {
                    next();
                    return parseUnary();
                }
            }
            return parsePower();
        }

        private double parsePower() {
            double base = parsePrimary();
            Tok t = peek();
            if (t.type() == Type.OP && "^".equals(t.name())) {
                next();
                return Math.pow(base, parseUnary());
            }
            return base;
        }

        private double parsePrimary() {
            Tok t = next();
            if (t.type() == Type.NUM) {
                return t.num();
            }
            if (t.type() == Type.LP) {
                double v = parseExpr();
                expect(Type.RP);
                return v;
            }
            if (t.type() == Type.IDENT) {
                if (peek().type() == Type.LP) {
                    next();
                    List<Double> args = new ArrayList<>();
                    if (peek().type() != Type.RP) {
                        args.add(parseExpr());
                        while (peek().type() == Type.COMMA) {
                            next();
                            args.add(parseExpr());
                        }
                    }
                    expect(Type.RP);
                    return callFunction(t.name(), args);
                }
                return variable(t.name());
            }
            throw new IllegalArgumentException("表达式语法错误：" + source);
        }

        private void expect(Type type) {
            if (peek().type() != type) {
                throw new IllegalArgumentException("表达式缺少 " + type + "：" + source);
            }
            next();
        }
    }

    private static double callFunction(String name, List<Double> a) {
        return switch (name) {
            case "floor" -> {
                require(name, a, 1);
                yield Math.floor(a.get(0));
            }
            case "ceil" -> {
                require(name, a, 1);
                yield Math.ceil(a.get(0));
            }
            case "round" -> {
                require(name, a, 1);
                yield Math.round(a.get(0));
            }
            case "abs" -> {
                require(name, a, 1);
                yield Math.abs(a.get(0));
            }
            case "sqrt" -> {
                require(name, a, 1);
                yield Math.sqrt(a.get(0));
            }
            case "pow" -> {
                require(name, a, 2);
                yield Math.pow(a.get(0), a.get(1));
            }
            case "min" -> {
                require(name, a, 2);
                yield Math.min(a.get(0), a.get(1));
            }
            case "max" -> {
                require(name, a, 2);
                yield Math.max(a.get(0), a.get(1));
            }
            default -> throw new IllegalArgumentException("未知函数：" + name);
        };
    }

    private static void require(String name, List<Double> a, int count) {
        if (a.size() != count) {
            throw new IllegalArgumentException("函数 " + name + " 需要 " + count + " 个参数，实际 " + a.size());
        }
    }
}
