package sh.pustka.quench.api.content;

/** What came of using a block or an item. */
public enum UseResult {
    /** Nothing happened, so whatever's next gets a turn: the item in hand, or the other hand. */
    PASS,
    /** It did something: the hand swings, and nothing else gets a turn. */
    SUCCESS,
    /** It did something without the hand swinging. */
    CONSUME,
    /** It couldn't be used, and nothing else gets a turn either. */
    FAIL
}
