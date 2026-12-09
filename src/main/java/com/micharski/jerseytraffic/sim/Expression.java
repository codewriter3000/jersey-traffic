package com.micharski.jerseytraffic.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Tiny arithmetic expression compiler, so scoring formulas can live in a config file.
 *
 * <p>Grammar: numbers, named variables, {@code + - * /}, unary minus, parentheses, and the
 * functions {@code min(a,b)}, {@code max(a,b)}, {@code clamp(x,lo,hi)}, {@code abs(x)}.
 * Unknown names are rejected when the expression is compiled, not when it is evaluated.
 */
public final class Expression {

    private final String source;
    private final ToDoubleFunction<Map<String, Double>> root;
    private final List<String> variables;

    private Expression(String source, ToDoubleFunction<Map<String, Double>> root, List<String> variables) {
        this.source = source;
        this.root = root;
        this.variables = List.copyOf(variables);
    }

    public static Expression compile(String source) {
        Parser p = new Parser(source);
        ToDoubleFunction<Map<String, Double>> root = p.parseExpression();
        p.skipSpaces();
        if (p.pos < source.length()) {
            throw p.error("unexpected '" + source.charAt(p.pos) + "'");
        }
        return new Expression(source, root, p.variables);
    }

    /** Names the expression reads, in first-use order. */
    public List<String> variables() {
        return variables;
    }

    public String source() {
        return source;
    }

    public double evaluate(Map<String, Double> values) {
        for (String v : variables) {
            if (!values.containsKey(v)) {
                throw new IllegalArgumentException("no value for '" + v + "' in: " + source);
            }
        }
        return root.applyAsDouble(values);
    }

    private static final class Parser {
        final String s;
        final List<String> variables = new ArrayList<>();
        int pos;

        Parser(String s) {
            this.s = s;
        }

        IllegalArgumentException error(String message) {
            return new IllegalArgumentException("formula error at column " + (pos + 1) + ": " + message + " in: " + s);
        }

        void skipSpaces() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        boolean eat(char c) {
            skipSpaces();
            if (pos < s.length() && s.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }

        void expect(char c) {
            if (!eat(c)) {
                throw error("expected '" + c + "'");
            }
        }

        ToDoubleFunction<Map<String, Double>> parseExpression() {
            ToDoubleFunction<Map<String, Double>> left = parseTerm();
            while (true) {
                if (eat('+')) {
                    ToDoubleFunction<Map<String, Double>> a = left;
                    ToDoubleFunction<Map<String, Double>> b = parseTerm();
                    left = m -> a.applyAsDouble(m) + b.applyAsDouble(m);
                } else if (eat('-')) {
                    ToDoubleFunction<Map<String, Double>> a = left;
                    ToDoubleFunction<Map<String, Double>> b = parseTerm();
                    left = m -> a.applyAsDouble(m) - b.applyAsDouble(m);
                } else {
                    return left;
                }
            }
        }

        ToDoubleFunction<Map<String, Double>> parseTerm() {
            ToDoubleFunction<Map<String, Double>> left = parseFactor();
            while (true) {
                if (eat('*')) {
                    ToDoubleFunction<Map<String, Double>> a = left;
                    ToDoubleFunction<Map<String, Double>> b = parseFactor();
                    left = m -> a.applyAsDouble(m) * b.applyAsDouble(m);
                } else if (eat('/')) {
                    ToDoubleFunction<Map<String, Double>> a = left;
                    ToDoubleFunction<Map<String, Double>> b = parseFactor();
                    left = m -> a.applyAsDouble(m) / b.applyAsDouble(m);
                } else {
                    return left;
                }
            }
        }

        ToDoubleFunction<Map<String, Double>> parseFactor() {
            skipSpaces();
            if (eat('-')) {
                ToDoubleFunction<Map<String, Double>> a = parseFactor();
                return m -> -a.applyAsDouble(m);
            }
            if (eat('(')) {
                ToDoubleFunction<Map<String, Double>> inner = parseExpression();
                expect(')');
                return inner;
            }
            if (pos >= s.length()) {
                throw error("unexpected end");
            }
            char c = s.charAt(pos);
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) {
                    pos++;
                }
                double value;
                try {
                    value = Double.parseDouble(s.substring(start, pos));
                } catch (NumberFormatException e) {
                    throw error("bad number '" + s.substring(start, pos) + "'");
                }
                return m -> value;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || s.charAt(pos) == '_')) {
                    pos++;
                }
                String name = s.substring(start, pos);
                if (eat('(')) {
                    List<ToDoubleFunction<Map<String, Double>>> args = new ArrayList<>();
                    if (!eat(')')) {
                        do {
                            args.add(parseExpression());
                        } while (eat(','));
                        expect(')');
                    }
                    return function(name, args);
                }
                if (!variables.contains(name)) {
                    variables.add(name);
                }
                return m -> m.get(name);
            }
            throw error("unexpected '" + c + "'");
        }

        ToDoubleFunction<Map<String, Double>> function(String name, List<ToDoubleFunction<Map<String, Double>>> a) {
            switch (name) {
                case "min":
                    requireArgs(name, a, 2);
                    return m -> Math.min(a.get(0).applyAsDouble(m), a.get(1).applyAsDouble(m));
                case "max":
                    requireArgs(name, a, 2);
                    return m -> Math.max(a.get(0).applyAsDouble(m), a.get(1).applyAsDouble(m));
                case "abs":
                    requireArgs(name, a, 1);
                    return m -> Math.abs(a.get(0).applyAsDouble(m));
                case "clamp":
                    requireArgs(name, a, 3);
                    return m -> Math.max(a.get(1).applyAsDouble(m),
                            Math.min(a.get(2).applyAsDouble(m), a.get(0).applyAsDouble(m)));
                default:
                    throw error("unknown function '" + name + "'");
            }
        }

        void requireArgs(String name, List<?> args, int count) {
            if (args.size() != count) {
                throw error(name + "() takes " + count + " argument(s)");
            }
        }
    }
}
