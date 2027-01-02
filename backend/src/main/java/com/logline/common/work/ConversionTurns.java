package com.logline.common.work;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 오래 걸리는 계산의 차례(설계 4.2, 5.1). 이미지 변환과 본문 정화가 각각 하나씩 가진다. 한 회원은 한 자리만 쓴다. 회원별 상태는 그 회원의
 * 요청이 있는 동안에만 둔다.
 */
public final class ConversionTurns {

    private static final class Member {

        private final Semaphore one = new Semaphore(1, true);
        private int requests;
    }

    private final Semaphore all;
    private final long waitNanos;
    private final Map<Long, Member> members = new HashMap<>();

    public ConversionTurns(int concurrent, long waitMillis) {
        this.all = new Semaphore(concurrent, true);
        this.waitNanos = TimeUnit.MILLISECONDS.toNanos(waitMillis);
    }

    /** 차례를 얻으면 돌려줄 때 닫는 값, 시간 안에 못 얻으면 null. */
    public Turn acquire(long memberId) throws InterruptedException {
        long deadline = System.nanoTime() + waitNanos;
        Member member = enter(memberId);
        boolean mine = false;
        boolean taken = false;
        try {
            // 자기 차례를 먼저 기다린다. 남는 요청은 공용 자리의 줄에 서지 않는다.
            mine = member.one.tryAcquire(waitNanos, TimeUnit.NANOSECONDS);
            taken = mine && all.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } finally {
            if (!taken) {
                if (mine) {
                    member.one.release();
                }
                leave(memberId);
            }
        }
        if (!taken) {
            return null;
        }
        return () -> {
            all.release();
            member.one.release();
            leave(memberId);
        };
    }

    /** 특정 회원의 요청이 아닌 계산(옛 글을 보여줄 때의 다시 정화)의 차례. 공용 자리만 쓴다. */
    public Turn acquireShared() throws InterruptedException {
        return all.tryAcquire(waitNanos, TimeUnit.NANOSECONDS) ? all::release : null;
    }

    public interface Turn extends AutoCloseable {

        @Override
        void close();
    }

    synchronized int waitingMembers() {
        return members.size();
    }

    private synchronized Member enter(long memberId) {
        Member member = members.computeIfAbsent(memberId, id -> new Member());
        member.requests++;
        return member;
    }

    private synchronized void leave(long memberId) {
        Member member = members.get(memberId);
        if (--member.requests == 0) {
            members.remove(memberId);
        }
    }
}
