package io.github.awot91.ledger.account;

public enum AccountType {

    /** Something the business owns, such as cash at the bank. A debit makes it grow. */
    ASSET(Direction.DEBIT),

    /** Something the business owes, such as a customer's balance. A credit makes it grow. */
    LIABILITY(Direction.CREDIT);

    private final Direction growsWith;

    AccountType(Direction growsWith) {
        this.growsWith = growsWith;
    }

    /** The "exact" methods throw on overflow instead of silently wrapping around to a negative balance. */
    long balanceAfter(long balance, Direction direction, long amount) {
        return direction == growsWith
                ? Math.addExact(balance, amount)
                : Math.subtractExact(balance, amount);
    }
}
