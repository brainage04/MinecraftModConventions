package io.github.brainage04.minecraftmodconventions;

import java.util.regex.Pattern;

public enum CaptionNumbers {
    ;

    public static final Pattern NUMBER = Pattern.compile(
            "\\p{Nd}|\\b(?:II|III|IV|V|VI|VII|VIII|IX|X|(?i:two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
                    + "|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty"
                    + "|seventy|eighty|ninety|hundred|twice|thrice))\\b");
}
