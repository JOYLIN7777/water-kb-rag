package com.joylin.waterkb.mapper;

/**
 * PasswordResetCodeRow 查询行。
 */
public class PasswordResetCodeRow {

    private Long id;
    private String codeHash;
    private Integer attempts;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCodeHash() {
        return codeHash;
    }

    public void setCodeHash(String codeHash) {
        this.codeHash = codeHash;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }
}
