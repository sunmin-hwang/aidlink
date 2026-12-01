package io.aidlink.security;

import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

public final class VersionedUser extends User {
    private static final long serialVersionUID = 1L;
    private final long userId;
    private final long credentialVersion;

    public VersionedUser(long userId, String email, String password, String role, long credentialVersion) {
        this(userId,email,password,role,credentialVersion,true);
    }
    public VersionedUser(long userId,String email,String password,String role,long credentialVersion,boolean enabled) {
        super(email,password,enabled,true,true,true,AuthorityUtils.createAuthorityList(role));
        this.userId = userId;
        this.credentialVersion = credentialVersion;
    }

    public long userId() { return userId; }
    public long credentialVersion() { return credentialVersion; }
}
