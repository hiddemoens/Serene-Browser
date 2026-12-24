package org.serene.android;

import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.icu.text.BreakIterator;

import java.util.Locale;

final class SpaceIcons {
    // Desktop Zen icon names with bundled Android drawables.
    static final String[] NAMES = """
            airplane american-football baseball basket bed bell book bookmark briefcase brush bug build cafe
            call card chat checkbox circle cloud code coins construct cutlery egg extension-puzzle eye
            fast-food fish flag flame flask folder game-controller globe globe-1 grid-2x2 grid-3x3 heart ice-cream
            image inbox key layers leaf lightning location lock-closed logo-github logo-rss logo-usd mail map
            megaphone moon music navigate nuclear page palette paw people pizza planet present rocket school
            shapes shirt skull square squares star star-1 stats-chart sun tada terminal ticket time trash
            triangle video volume-high wallet warning water weight
            """.strip().split("\\s+");

    private SpaceIcons() {}

    static boolean isEmoji(String value) {
        return !value.isEmpty() && firstCharacterEnd(value) == value.length()
                && (value.codePoints().anyMatch(c -> UCharacter.hasBinaryProperty(c, UProperty.EMOJI_PRESENTATION))
                    || (value.indexOf('\ufe0f') >= 0 || value.indexOf('\u20e3') >= 0)
                    && value.codePoints().anyMatch(c -> UCharacter.hasBinaryProperty(c, UProperty.EMOJI)));
    }

    private static int firstCharacterEnd(String value) {
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(value);
        return characters.next();
    }
}
