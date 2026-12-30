package ee.extras.pcb.lang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Лексер игрового Python-подобного языка (doc:59 §6.1).
 * Генерирует токены включая INDENT/DEDENT по отступам (как Python).
 * Не wykonává код — только разбивает исходник на токены с русской диагностикой.
 */
public final class Lexer {
    private final String source;
    private final String[] lines;
    private final List<Token> tokens = new ArrayList<>();
    private final Deque<Integer> indentStack = new ArrayDeque<>();

    private int lineNo = 1;
    private boolean expectIndent = false;

    public Lexer(String source) {
        this.source = source;
        this.lines = source.split("\n", -1);
        this.indentStack.push(0); // виртуальный базовый отступ
    }

    public List<Token> tokenize() throws LangError {
        for (int i = 0; i < lines.length; i++) {
            lineNo = i + 1;
            String line = lines[i];

            if (line.length() > LangLimits.MAX_LINE_LENGTH) {
                throw new LangError(
                        "Строка слишком длинная (" + line.length() + " > "
                                + LangLimits.MAX_LINE_LENGTH + " символов)", lineNo);
            }

            // Ведущие пробелы/табуляция — отступ.
            int indent = 0;
            int pos = 0;
            while (pos < line.length()
                    && (line.charAt(pos) == ' ' || line.charAt(pos) == '\t')) {
                indent += (line.charAt(pos) == '\t') ? 8 : 1;
                pos++;
            }

            // Кодовая часть строки (без отступа, до комментария).
            String code = stripComment(line, pos);

            // Пустая строка или только комментарий — пропускаем.
            if (code.trim().isEmpty()) {
                continue;
            }

            // Обработка отступов.
            if (expectIndent) {
                if (indent <= indentStack.peek()) {
                    throw new LangError("Ожидался отступ после ':'", lineNo);
                }
                indentStack.push(indent);
                tokens.add(new Token(TokenType.INDENT, "", lineNo, 1));
                expectIndent = false;
            } else {
                while (indent < indentStack.peek()) {
                    indentStack.pop();
                    tokens.add(new Token(TokenType.DEDENT, "", lineNo, 1));
                }
                if (indent > indentStack.peek()) {
                    throw new LangError("Неожиданный отступ", lineNo);
                }
            }

            // Токенизация кодовой части.
            tokenizeLine(code, lineNo, pos + 1);

            tokens.add(new Token(TokenType.NEWLINE, "", lineNo, line.length() + 1));

            // Блок-открывающие ключевые слова ждут отступ на следующей строке.
            String trimmed = code.trim();
            if (!trimmed.isEmpty() && trimmed.endsWith(":")) {
                String first = trimmed.split("\\s+", 2)[0];
                if (first.endsWith(":")) {
                    first = first.substring(0, first.length() - 1);
                }
                if (first.equals("if") || first.equals("elif")
                        || first.equals("else") || first.equals("while")
                        || first.equals("for") || first.equals("def")) {
                    expectIndent = true;
                }
            }
        }

        // Завершение источника: закрываем все открытые отступы.
        while (indentStack.size() > 1) {
            indentStack.pop();
            tokens.add(new Token(TokenType.DEDENT, "", lines.length, 1));
        }

        tokens.add(new Token(TokenType.EOF, "", lines.length, 1));
        return tokens;
    }

    /** Удаляет комментарий (# до конца строки), не трогая # внутри строковых литералов. */
    private static String stripComment(String line, int start) {
        StringBuilder out = new StringBuilder();
        boolean inString = false;
        char quote = 0;
        for (int i = start; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < line.length()) {
                    out.append(line.charAt(i + 1));
                    i++;
                } else if (c == quote) {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                quote = '"';
                out.append(c);
                continue;
            }
            if (c == '#') {
                break; // комментарий до конца строки
            }
            out.append(c);
        }
        return out.toString();
    }

    private void tokenizeLine(String code, int lineNo, int baseColumn) throws LangError {
        int i = 0;
        int n = code.length();
        while (i < n) {
            char c = code.charAt(i);
            int column = baseColumn + i;

            if (c == ' ' || c == '\t') {
                i++;
                continue;
            }

            // Комментарий (защита, если stripComment не убрал).
            if (c == '#') {
                return;
            }

            // Строковый литерал "..." (только для вывода, но лексер не ограничивает gebruik).
            if (c == '"') {
                i++;
                StringBuilder sb = new StringBuilder();
                while (i < n && code.charAt(i) != '"') {
                    char ch = code.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        i++;
                        char esc = code.charAt(i);
                        switch (esc) {
                            case 'n' -> sb.append('\n');
                            case 't' -> sb.append('\t');
                            case '"' -> sb.append('"');
                            case '\\' -> sb.append('\\');
                            default -> sb.append(esc);
                        }
                    } else {
                        sb.append(ch);
                    }
                    i++;
                }
                if (i >= n) {
                    throw new LangError("Незакрыт строковый литерал", lineNo);
                }
                i++; // закрывающая "
                if (sb.length() > LangLimits.MAX_TOKEN_LENGTH) {
                    throw new LangError("Строковый литерал слишком длинный", lineNo);
                }
                tokens.add(new Token(TokenType.STRING, sb.toString(), lineNo, column));
                continue;
            }

            // Целое число.
            if (Character.isDigit(c)) {
                int start = i;
                while (i < n && Character.isDigit(code.charAt(i))) {
                    i++;
                }
                String numText = code.substring(start, i);
                if (numText.length() > LangLimits.MAX_TOKEN_LENGTH) {
                    throw new LangError("Целый литерал слишком длинный", lineNo);
                }
                try {
                    Long.parseLong(numText);
                } catch (NumberFormatException e) {
                    throw new LangError("Целый литерал слишком велик", lineNo);
                }
                tokens.add(new Token(TokenType.INT, numText, lineNo, column));
                continue;
            }

            // Имя или ключевое слово.
            if (Character.isJavaIdentifierStart(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isJavaIdentifierPart(code.charAt(i)) || code.charAt(i) == '_')) {
                    i++;
                }
                String word = code.substring(start, i);
                if (word.length() > LangLimits.MAX_TOKEN_LENGTH) {
                    throw new LangError("Имя слишком длинное", lineNo);
                }
                TokenType kw = keyword(word);
                tokens.add(new Token(kw != null ? kw : TokenType.NAME, word, lineNo, column));
                continue;
            }

            // Двухсимвольные операторы: += -= *= %= == != <= >= // << >>
            if (i + 1 < n) {
                String two = code.substring(i, i + 2);
                TokenType tt = twoChar(two);
                if (tt != null) {
                    if (tt == TokenType.SLASH_SLASH && i + 3 <= n && code.charAt(i + 2) == '=') {
                        tokens.add(new Token(TokenType.SLASH_SLASH_ASSIGN, "//=", lineNo, column));
                        i += 3;
                    } else {
                        tokens.add(new Token(tt, two, lineNo, column));
                        i += 2;
                    }
                    continue;
                }
            }

            // Три символа: += -= *= //= %=
            TokenType tt3 = threeChar(code, i, n);
            if (tt3 != null) {
                tokens.add(new Token(tt3, code.substring(i, i + 3), lineNo, column));
                i += 3;
                continue;
            }

            // Односимвольные (включая ~ — побитовое НЕ, §6.1 unary).
            TokenType tt = oneChar(c);
            if (tt != null) {
                tokens.add(new Token(tt, String.valueOf(c), lineNo, column));
                i++;
                continue;
            }

            throw new LangError("Неизвестный символ: '" + c + "'", lineNo);
        }
    }

    private static TokenType threeChar(String code, int i, int n) {
        if (i + 3 <= n) {
            return switch (code.substring(i, i + 3)) {
                case "//=" -> TokenType.SLASH_SLASH_ASSIGN;
                default -> null;
            };
        }
        return null;
    }

    private static TokenType twoChar(String two) {
        return switch (two) {
            case "+=" -> TokenType.PLUS_ASSIGN;
            case "-=" -> TokenType.MINUS_ASSIGN;
            case "*=" -> TokenType.STAR_ASSIGN;
            case "%=" -> TokenType.PERCENT_ASSIGN;
            case "==" -> TokenType.EQ;
            case "!=" -> TokenType.NE;
            case "<=" -> TokenType.LE;
            case ">=" -> TokenType.GE;
            case "//" -> TokenType.SLASH_SLASH;
            case "<<" -> TokenType.LSHIFT;
            case ">>" -> TokenType.RSHIFT;
            default -> null;
        };
    }

    private static TokenType oneChar(char c) {
        return switch (c) {
            case '+' -> TokenType.PLUS;
            case '-' -> TokenType.MINUS;
            case '*' -> TokenType.STAR;
            case '%' -> TokenType.PERCENT;
            case '&' -> TokenType.AMP;
            case '|' -> TokenType.PIPE;
            case '^' -> TokenType.XOR;
            case '~' -> TokenType.TILDE;
            case '<' -> TokenType.LT;
            case '>' -> TokenType.GT;
            case '(' -> TokenType.LPAREN;
            case ')' -> TokenType.RPAREN;
            case '[' -> TokenType.LBRACKET;
            case ']' -> TokenType.RBRACKET;
            case '.' -> TokenType.DOT;
            case ',' -> TokenType.COMMA;
            case ':' -> TokenType.COLON;
            case '=' -> TokenType.ASSIGN;
            default -> null;
        };
    }

    private static TokenType keyword(String word) {
        return switch (word) {
            case "if" -> TokenType.IF;
            case "elif" -> TokenType.ELIF;
            case "else" -> TokenType.ELSE;
            case "while" -> TokenType.WHILE;
            case "for" -> TokenType.FOR;
            case "in" -> TokenType.IN;
            case "range" -> TokenType.RANGE;
            case "break" -> TokenType.BREAK;
            case "continue" -> TokenType.CONTINUE;
            case "pass" -> TokenType.PASS;
            case "label" -> TokenType.LABEL;
            case "goto" -> TokenType.GOTO;
            case "gosub" -> TokenType.GOSUB;
            case "return" -> TokenType.RETURN;
            case "def" -> TokenType.DEF;
            case "True" -> TokenType.TRUE;
            case "False" -> TokenType.FALSE;
            case "not" -> TokenType.NOT;
            case "and" -> TokenType.AND;
            case "or" -> TokenType.OR;
            case "wait" -> TokenType.WAIT;
            case "pin" -> TokenType.PIN;
            case "halt" -> TokenType.HALT;
            default -> null;
        };
    }
}
