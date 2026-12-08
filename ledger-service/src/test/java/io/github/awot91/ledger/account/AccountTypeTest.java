package io.github.awot91.ledger.account;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountTypeTest {

    @Test
    void aDebitGrowsWhatTheBusinessOwns() {
        assertThat(AccountType.ASSET.balanceAfter(100, Direction.DEBIT, 30)).isEqualTo(130);
        assertThat(AccountType.ASSET.balanceAfter(100, Direction.CREDIT, 30)).isEqualTo(70);
    }

    @Test
    void aCreditGrowsWhatTheBusinessOwes() {
        assertThat(AccountType.LIABILITY.balanceAfter(100, Direction.CREDIT, 30)).isEqualTo(130);
        assertThat(AccountType.LIABILITY.balanceAfter(100, Direction.DEBIT, 30)).isEqualTo(70);
    }

    @Test
    void anOverflowIsAnErrorNotANegativeBalance() {
        assertThatThrownBy(() -> AccountType.LIABILITY.balanceAfter(Long.MAX_VALUE, Direction.CREDIT, 1))
                .isInstanceOf(ArithmeticException.class);
    }
}
