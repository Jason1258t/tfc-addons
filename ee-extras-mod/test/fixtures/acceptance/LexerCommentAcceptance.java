// Opt-in objective fixture. The baseline intentionally fails escaped quote/hash.
import ee.extras.pcb.lang.LangError;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.TokenType;

public final class LexerCommentAcceptance {
    private static void string(String source, String expected) throws LangError {
        var values = new Lexer(source).tokenize().stream()
                .filter(token -> token.type == TokenType.STRING).map(token -> token.text).toList();
        if (!values.equals(java.util.List.of(expected))) {
            throw new AssertionError("Expected " + expected + ", got " + values);
        }
    }

    public static void main(String[] args) throws LangError {
        // Exact escaped quote inside a quoted literal; # is data, not a comment.
        string("print(\"a\\\"#b\") # outside", "a\"#b");
        string("print(\"a#b\") # outside", "a#b");
        // An even number of backslashes before the closing quote must not consume the true comment.
        string("print(\"a\\\\\") # outside", "a\\");
        try {
            new Lexer("print(\"unterminated").tokenize();
            throw new AssertionError("Unterminated literal should be rejected");
        } catch (LangError accepted) {
            if (accepted.line != 1) throw new AssertionError("Wrong diagnostic line");
        }
        System.out.println("LexerCommentAcceptance: 4 checks passed");
    }
}
