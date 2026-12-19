package com.travelagent.travelplanner.auth.infrastructure.persistence;

import com.travelagent.travelplanner.auth.domain.UserAccount;
import com.travelagent.travelplanner.auth.domain.UserRepository;
import com.travelagent.travelplanner.common.security.SensitiveFieldCipher;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 基于 MyBatis 的用户仓储实现。
 *
 * <p>写入时加密 email / phone 并维护 email_hash 查找指纹；读取时解密。
 * 字段加密关闭时原样读写，兼容历史明文数据。</p>
 */
@Repository
public class MyBatisUserRepository implements UserRepository {

    private final UserAccountMapper mapper;
    private final SensitiveFieldCipher cipher;

    /**
     * 旧构造路径：字段加密关闭。
     *
     * @param mapper 用户 Mapper
     */
    public MyBatisUserRepository(UserAccountMapper mapper) {
        this(mapper, SensitiveFieldCipher.disabled());
    }

    /**
     * 创建仓储。
     *
     * @param mapper 用户 Mapper
     * @param cipher 敏感字段加解密器
     */
    @Autowired
    public MyBatisUserRepository(UserAccountMapper mapper, SensitiveFieldCipher cipher) {
        this.mapper = mapper;
        this.cipher = cipher;
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        return Optional.ofNullable(mapper.findByUsername(username)).map(this::toDomain);
    }

    @Override
    public Optional<UserAccount> findByEmail(String email) {
        String hash = cipher.hash(email);
        return Optional.ofNullable(mapper.findByEmail(email, hash)).map(this::toDomain);
    }

    @Override
    public Optional<UserAccount> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(this::toDomain);
    }

    @Override
    public void updateProfile(
            long userId,
            String username,
            String email,
            String passwordHash,
            String nickname,
            String phone,
            String bio) {
        mapper.updateProfile(
                userId,
                username,
                cipher.encrypt(email),
                cipher.hash(email),
                passwordHash,
                nickname,
                cipher.encrypt(phone),
                bio);
    }

    @Override
    public void updateAvatarUrl(long userId, String avatarUrl) {
        mapper.updateAvatarUrl(userId, avatarUrl);
    }

    @Override
    public void softDelete(
            long userId,
            String anonymousUsername,
            String anonymousEmail,
            String passwordHash) {
        mapper.softDelete(
                userId,
                anonymousUsername,
                cipher.encrypt(anonymousEmail),
                cipher.hash(anonymousEmail),
                passwordHash);
    }

    @Override
    public void createUser(String username, String email, String passwordHash, String nickname) {
        mapper.insertUser(username, cipher.encrypt(email), cipher.hash(email), passwordHash, nickname);
        mapper.assignRoleByUsername(username, "USER");
        mapper.assignHeadquartersByUsername(username);
    }

    @Override
    public void updateLastLoginTime(long id) {
        mapper.updateLastLoginTime(id);
    }

    @Override
    public void createLocalUser(String username, String email, String passwordHash, String nickname) {
        mapper.insertLocalUser(username, cipher.encrypt(email), cipher.hash(email), passwordHash, nickname);
        mapper.assignRoleByUsername(username, "USER");
        mapper.assignHeadquartersByUsername(username);
    }

    @Override
    public void createLocalAdmin(String username, String email, String passwordHash, String nickname) {
        mapper.insertLocalAdmin(username, cipher.encrypt(email), cipher.hash(email), passwordHash, nickname);
        mapper.assignRoleByUsername(username, "SUPER_ADMIN");
        mapper.assignHeadquartersByUsername(username);
    }

    private UserAccount toDomain(UserAccountRow row) {
        return new UserAccount(
                row.id(),
                row.username(),
                cipher.decrypt(row.email()),
                row.passwordHash(),
                row.status(),
                row.nickname(),
                cipher.decrypt(row.phone()),
                row.avatarUrl(),
                row.bio(),
                row.createTime(),
                row.lastLoginTime());
    }
}
