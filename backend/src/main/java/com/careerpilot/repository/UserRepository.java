package com.careerpilot.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    private final JdbcTemplate db;

    public UserRepository(JdbcTemplate db) {
        this.db = db;
    }

    public void insert(String id, String username, String passwordHash, String createdAt) {
        db.update("INSERT INTO cp_user(id,username,password_hash,created_at) VALUES(?,?,?,?)",
                id, username, passwordHash, createdAt);
    }

    public Optional<Map<String, Object>> findByUsername(String username) {
        var rows = db.queryForList("SELECT id,username,password_hash FROM cp_user WHERE username=?", username);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findSummaryById(String id) {
        var rows = db.queryForList("SELECT id,username FROM cp_user WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public boolean lockById(String id) {
        List<String> rows = db.queryForList("SELECT id FROM cp_user WHERE id=? FOR UPDATE", String.class, id);
        return !rows.isEmpty();
    }
}
