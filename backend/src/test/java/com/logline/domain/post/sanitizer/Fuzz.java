package com.logline.domain.post.sanitizer;

import static com.logline.domain.post.sanitizer.Attacks.KEY;

import java.util.Random;

/** 태그와 속성, 따옴표, 주석 조각을 마구 이어 붙인 HTML */
public final class Fuzz {

    private static final String OTHER = "BBBBBBBBBBBBBBBBBBBBBB";

    private static final String[] PIECES = ("<a\u00a0title=\"` {{\">x</a> <img\u00a0src=/i/AAAAAAAAAAAAAAAAAAAAAA\u00a0alt=\"`{\"> ` `` {{ }} { title=` alt={{ href=https://a.test/` <p> </p> <b> </b> <i> </i> <a\u00a0 <a </a> <div> </div> <span> </span> <table> </table> <tr> <td> "
            + "<ul> <li> </ul> <ol> <pre> </pre> <h1> </h1> <h2> <br> <hr> <img <svg> </svg> <math> </math> <script> "
            + "</script> <style> </style> <template> </template> <noscript> </noscript> <iframe> <object> <title> "
            + "<textarea> </textarea> <plaintext> <select> <option> <form> </form> <caption> <details> <summary> "
            + "<foreignObject> <mtext> <mglyph> <annotation-xml> <xmp> <frameset> <body> <head> <html> <!-- --> "
            + "--!> <![CDATA[ ]]> </ / > < = \" ' \u0060 & ; # &lt; &#106; &#x; \\ ( ) { } : url( expression( var( "
            + "href= src= style= class= title= alt= onerror=alert(1) onclick= open colspan= "
            + "javascript: data: https://a.test/ mailto:a@b //evil.test/x /i/" + KEY + " /i/" + OTHER
            + " color: width: padding: -1px red 10px ; text 글 한 😀 \n \n \t \r \u0000").split(" ");

    public static String document(Random random) {
        StringBuilder input = new StringBuilder();
        int length = 1 + random.nextInt(40);
        for (int i = 0; i < length; i++) {
            input.append(PIECES[random.nextInt(PIECES.length)]);
            if (random.nextInt(3) == 0) {
                input.append(' ');
            }
            if (random.nextInt(6) == 0) {
                input.append('>');
            }
        }
        return input.toString();
    }

    private Fuzz() {
    }
}
