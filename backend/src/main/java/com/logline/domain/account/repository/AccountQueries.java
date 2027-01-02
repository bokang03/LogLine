package com.logline.domain.account.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class AccountQueries {

    /** subject는 운영자 판단에만 쓰고 응답에 넣지 않는다. */
    public record Profile(String provider, String subject, String nickname, String handle, Instant joinedAt,
            long usedBytes) {
        @Override
        public String toString() {
            return "Profile";
        }
    }

    public record Consent(String type, String version, Instant agreedAt) {
    }

    private final JdbcClient db;

    AccountQueries(JdbcClient db) {
        this.db = db;
    }

    public Optional<Profile> profile(long memberId) {
        return db.sql("SELECT u.social_provider, u.social_id, u.nickname, u.created_at, b.handle, b.image_bytes"
                        + " FROM users u JOIN blogs b ON b.user_id = u.id WHERE u.id = ?")
                .param(memberId)
                .query((row, index) -> new Profile(row.getString("social_provider"), row.getString("social_id"),
                        row.getString("nickname"), row.getString("handle"),
                        row.getTimestamp("created_at").toInstant(), row.getLong("image_bytes")))
                .optional();
    }

    public List<Consent> consents(long memberId) {
        return db.sql("SELECT type, document_version, agreed_at FROM consents WHERE user_id = ? ORDER BY id")
                .param(memberId)
                .query((row, index) -> new Consent(row.getString("type"), row.getString("document_version"),
                        row.getTimestamp("agreed_at").toInstant()))
                .list();
    }
}
