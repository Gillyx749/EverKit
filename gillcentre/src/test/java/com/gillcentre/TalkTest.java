package com.gillcentre;

import java.util.*;

public class TalkTest {
    static int bad;
    static void is(String what, Object got, Object want) { boolean ok = got.equals(want); if (!ok) bad++; System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : "\n   got  " + got + "\n   want " + want)); }
    @org.junit.Test public void works() {
        List<Talk.Bot> cast = Arrays.asList(new Talk.Bot("Nova", "Cheerful."), new Talk.Bot("Rex", "Grumpy."), new Talk.Bot("Ann", "Wise."));
        List<Talk.Line> l = new ArrayList<>();
        is("first to speak", Talk.next(cast, l), 0);
        is("opening", Talk.turn(l, "Nova", 1000), "The conversation is just starting. Write Nova's opening message.");
        l.add(new Talk.Line("Nova", "Hi")); is("then", Talk.next(cast, l), 1);
        l.add(new Talk.Line("", "Hello both")); is("human doesn't use up a turn", Talk.next(cast, l), 1);
        l.add(new Talk.Line("", "ann, what about you?")); is("called by name", Talk.next(cast, l), 2);
        l.set(2, new Talk.Line("", "Annoying!")); is("not part of a word", Talk.next(cast, l), 1);
        l.add(new Talk.Line("Ann", "Yes\nindeed")); is("goes round", Talk.next(cast, l), 0);
        is("answers the human", Talk.turn(l.subList(0, 2), "Rex", 1000).endsWith("Write Rex's reply to what the human just said."), true);
        is("transcript", Talk.turn(l, "Nova", 1000), "The conversation so far:\n\nNova: Hi\n\nThe human: Hello both\n\nThe human: Annoying!\n\nAnn: Yes indeed\n\nWrite Nova's next message.");
        List<Talk.Line> big = new ArrayList<>();
        for (int i = 0; i < 100; i++) big.add(new Talk.Line("Rex", "line " + i + " " + new String(new char[80]).replace('\0', 'z')));
        String a = Talk.turn(big, "Ann", 3000); is("kept short", a.length() < 3100, true); is("keeps the newest", a.contains("line 99 "), true);
        int same = 0;
        for (int i = 0; i < 6; i++) { String before = Talk.turn(big, "Ann", 3000); big.add(new Talk.Line("Ann", "more " + i + new String(new char[80]).replace('\0', 'y'))); if (Talk.turn(big, "Rex", 3000).startsWith(before.substring(0, before.length() - 30))) same++; }
        is("start stays put most turns", same >= 4, true);
        is("name removed", Talk.clean("**Rex:** Bah.", "Rex", cast), "Bah.");
        is("someone else's turn removed", Talk.clean("Bah.\n\nNova: Oh Rex!", "Rex", cast), "Bah.");
        is("quotes removed", Talk.clean("\u201cBah.\u201d", "Rex", cast), "Bah.");
        is("inner quotes kept", Talk.clean("\"Bah\" is what \"he\" said", "Rex", cast), "\"Bah\" is what \"he\" said");
        is("odd name is safe", Talk.clean("R.(x: Hi", "R.(x", Arrays.asList(new Talk.Bot("R.(x", ""))), "Hi");
        is("cut to a sentence", Talk.whole("One is done. Two is done! Three is no"), "One is done. Two is done!");
        is("nothing to cut", Talk.whole("No end here"), "No end here");
        if (bad > 0) throw new AssertionError(bad + " failed");
    }
}
