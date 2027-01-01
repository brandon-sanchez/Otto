package otto.dynasty;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import otto.directory.DirectoryPlayer;
import otto.research.PlayerResearch;
import otto.research.ReturnTimeline;

/**
 * The injury that ended a player's season.
 *
 * @param torn what he tore, "ACL" or "Achilles"; empty for any other injury
 * @param week the NFL week he tore it in, when a story says
 */
record SeasonInjury(Optional<String> torn, OptionalInt week) {

    private static final Pattern TEAR = Pattern.compile("(?i)\\b(?:tore|tears|torn)\\b"
            + "(?:\\s(?!and\\b)[a-z]+){0,3}\\s(ACL|Achilles)\\b|\\b(ACL|Achilles)(?:\\stendon)?\\stear\\b");
    private static final Pattern DOUBTED = Pattern.compile("(?i)\\b(?:fear\\w*|suspect\\w*|possible"
            + "|potential|partial\\w*|avoid\\w*|not|no|could|may|might|last (?:year|season)"
            + "|previous\\w*|20\\d\\d)\\b");
    private static final Pattern WEEK_OF_IT = Pattern.compile("(?i)^(?:(?!\\b(?:out|miss\\w*|return\\w*"
            + "|back|surgery|until|before)\\b).)*?\\b(?:in|during)\\s(?:[a-z'\u2019]+\\s){0,3}"
            + "week (\\d{1,2})\\b");

    /** Returns empty unless the newest story on his return says he is out for the season. */
    static Optional<SeasonInjury> in(PlayerResearch research, DirectoryPlayer player,
            Instant now) {
        if (!(ReturnTimeline.from(research, now) instanceof ReturnTimeline.SeasonEnding)) {
            return Optional.empty();
        }
        Optional<String> torn = Optional.empty();
        for (String sentence : PlayerNews.sentences(research, player.fullName(), now,
                ReturnTimeline.NEWS_WINDOW)) {
            Matcher tear = TEAR.matcher(sentence);
            if (!tear.find() || DOUBTED.matcher(sentence).find()) {
                continue;
            }
            String part = tear.group(1) != null ? tear.group(1) : tear.group(2);
            String name = part.equalsIgnoreCase("ACL") ? "ACL" : "Achilles";
            if (contradictsListed(name, player)) {
                continue;
            }
            torn = torn.or(() -> Optional.of(name));
            Matcher week = WEEK_OF_IT.matcher(sentence.substring(tear.end()));
            if (week.find() && torn.get().equals(name)) {
                return Optional.of(new SeasonInjury(torn,
                        OptionalInt.of(Integer.parseInt(week.group(1)))));
            }
        }
        return Optional.of(new SeasonInjury(torn, OptionalInt.empty()));
    }

    private static boolean contradictsListed(String torn, DirectoryPlayer player) {
        return player.injury().map(String::toLowerCase)
                .filter(listed -> !listed.contains(torn.equals("ACL") ? "knee" : "achilles"))
                .isPresent();
    }
}
