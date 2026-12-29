package otto.advice;

import java.util.List;
import java.util.Locale;

/**
 * The rules a checked answer can break. Each has a short code that says
 * nothing about the answer itself, so it can be counted across answers
 * without keeping what any of them said.
 */
public enum AdviceRule {
    /** The reply is the JSON object the instructions ask for. */
    READABLE,
    /** Every player named is in the evidence, and the answer may bring him up. */
    PLAYERS,
    /** A player is introduced by full name. */
    FULL_NAMES,
    /** Every number and rank is in the evidence about the player it is put on. */
    NUMBERS,
    /** A rank is written the way the evidence writes it. */
    RANK_WORDING,
    /** Every claim cites evidence that supports it. */
    CLAIMS,
    /** A projection comparison holds. */
    COMPARISONS,
    /** The lineup move is legal. */
    MOVE,
    /** The roster plan is legal and said in plain words. */
    PLAN,
    /** Advice that depends on an unknown says so. */
    CONDITIONS,
    /** A dollar amount stays inside the verified budget. */
    BUDGET,
    /** The text keeps the voice, such as never writing a confidence label. */
    VOICE,
    /** The text names the kickoff when the evidence asks for it. */
    KICKOFF,
    /** The text stays under its limit. */
    LENGTH,
    /** A matchup is described in words, with its dot. */
    MATCHUP_WORDING,
    /** An estimate is called one. */
    ESTIMATE_WORDING,
    /** A below-expected figure is said to be below. */
    SIGN_WORDING,
    /** The user's habits go unmentioned. */
    HABITS,
    /** The answer has the lines or entries the instructions ask for. */
    LAYOUT,
    /** Each player stays in the trade offer the evidence puts him in. */
    OFFERS,
    /** A pick outside the positions the user asked for is explained. */
    FOCUS,
    /** A waiver bid is legal. */
    BID,
    /** A waiver claim's drop is legal. */
    DROP,
    /** Claims placed together fit the roster and the budget. */
    TOGETHER;

    /** Returns the rule's code, such as {@code full_names}. */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns a failure of this rule.
     *
     * @param message what was wrong, written for the model
     */
    public CheckFailure broken(String message) {
        return new CheckFailure(this, message);
    }

    /** Returns one failure of this rule per message. */
    public List<CheckFailure> broken(List<String> messages) {
        return messages.stream().map(this::broken).toList();
    }
}
