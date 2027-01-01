package com.logline.image.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConversionTurnsTest {

    @Test
    void oneTurnPerMemberTwoInTotalAndNothingIsKeptAfterwards() throws Exception {
        ConversionTurns turns = new ConversionTurns(2, 100);
        ConversionTurns.Turn first = turns.acquire(1);
        assertThat(first).isNotNull();
        assertThat(turns.acquire(1)).as("같은 회원의 둘째").isNull();
        ConversionTurns.Turn second = turns.acquire(2);
        assertThat(second).isNotNull();
        assertThat(turns.acquire(3)).as("셋째 회원").isNull();
        first.close();
        ConversionTurns.Turn third = turns.acquire(3);
        assertThat(third).isNotNull();
        second.close();
        third.close();
        assertThat(turns.waitingMembers()).isZero();
        turns.acquire(1).close();
        assertThat(turns.waitingMembers()).isZero();
    }
}
