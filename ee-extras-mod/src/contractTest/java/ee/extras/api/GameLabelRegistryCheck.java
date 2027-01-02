package ee.extras.api;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;

public final class GameLabelRegistryCheck {
    private static void check(boolean yes) { if (!yes) throw new AssertionError(); }
    private static GameLabelRegistry.Source<String> s(String block, String cached) { return new GameLabelRegistry.Source<>(block,cached); }
    public static void main(String[] args) throws Exception {
        final int U = GameLabelRegistry.UNAVAILABLE;
        var r = new GameLabelRegistry<String>();
        var vocabulary = new HashMap<>(Map.of("test:ok",17,"test:other",3));
        var calls = new AtomicInteger();
        check(r.register(1,"test:provider","test:block",vocabulary,x->{calls.incrementAndGet();return x;}));
        vocabulary.put("test:ok",99); // Immutable registered snapshot of vocabulary.
        check(!r.register(2,"other:wrong","other:block",Map.of("test:ok",1),x->x));
        check(!r.register(1,"bad id","other:block",Map.of("test:ok",1),x->x));
        check(!r.register(1,"other:bad","other:block",Map.of("test:ok",-1),x->x));
        check(!r.register(1,"other:bad","other:block",Map.of("test:ok",1,"test:other",1),x->x));
        check(r.readUnique(false,List.of(s("test:block","test:ok")))==U && calls.get()==0);
        check(r.readUnique(true,List.of(s("test:block","test:ok"),s("test:block","test:other")))==U && calls.get()==0);
        check(r.readUnique(true,List.of(s("test:block",null)))==U && calls.get()==0);
        check(r.readUnique(true,List.of(s("unknown:block","test:ok")))==U && calls.get()==0);
        check(r.readUnique(true,Arrays.asList((GameLabelRegistry.Source<String>)null))==U && calls.get()==0);
        check(r.readUnique(true,List.of(s("test:block","test:ok")))==17 && calls.get()==1);
        check(r.readUnique(true,List.of(s("test:block","test:missing")))==U && calls.get()==2);
        check(r.readUnique(true,List.of())==U && calls.get()==2); // No retained value.
        check(!r.register(1,"late:provider","late:block",Map.of("test:ok",1),x->x));
        var dup = new GameLabelRegistry<String>();
        check(dup.register(1,"test:provider","test:first",Map.of("test:ok",17),x->x));
        check(!dup.register(1,"test:provider","test:second",Map.of("test:ok",17),x->x));
        check(dup.readUnique(true,List.of(s("test:first","test:ok")))==U);
        check(dup.readUnique(true,List.of(s("test:second","test:ok")))==U);
        var dupBlock = new GameLabelRegistry<String>();
        check(dupBlock.register(1,"test:first","test:block",Map.of("test:ok",17),x->x));
        check(!dupBlock.register(1,"test:second","test:block",Map.of("test:ok",17),x->x));
        check(dupBlock.readUnique(true,List.of(s("test:block","test:ok")))==U);
        var failed = new GameLabelRegistry<String>();
        check(failed.register(1,"test:first","test:block",Map.of("test:ok",17),x->{throw new IllegalStateException();}));
        check(failed.readUnique(true,List.of(s("test:block","test:ok")))==U);
        ModuleContract contract = new ModuleContract();
        var snapshot = new ModuleContract.ModuleDef("snapshot");
        snapshot.addRegister("token", ModuleContract.Access.READ, false);
        contract.addModule(snapshot);
        Compiler.compile(new Parser(new Lexer("x = snapshot.token\nhalt()\n").tokenize()).parse(),contract);
        for (String invalid : List.of("snapshot.token = 1\nhalt()\n","x = snapshot.value\nhalt()\n","x = missing.token\nhalt()\n")) {
            try {
                Compiler.compile(new Parser(new Lexer(invalid).tokenize()).parse(),contract);
                throw new AssertionError("accepted invalid module contract");
            } catch (CompilerError expected) { }
        }
        System.out.println("PASS: immutable label vocab, unavailable, duplicate provider/block, unique source, late register, no stale value, read-only compiler token");
    }
}
