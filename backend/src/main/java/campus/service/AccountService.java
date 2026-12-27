package campus.service;

import campus.dto.Credentials;
import campus.exception.ConflictException;
import org.springframework.dao.DuplicateKeyException;
import campus.entity.Account;
import campus.mapper.AccountMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

import static campus.exception.BusinessException.require;

@Service
public class AccountService {
    private final AccountMapper accounts;
    private final BCryptPasswordEncoder encoder;

    public AccountService(AccountMapper accounts, BCryptPasswordEncoder encoder) {
        this.accounts = accounts;
        this.encoder = encoder;
    }

    private void validate(Credentials credentials) {
        require(credentials.name() != null && credentials.name().matches("[a-zA-Z0-9_一-龥]{2,24}"),
                "用户名限 2–24 位汉字、字母、数字或下划线");
        String password = credentials.password();
        require(password != null && password.length() >= 8 && password.getBytes(StandardCharsets.UTF_8).length <= 72,
                "密码至少 8 位，最多 72 字节");
    }

    public Account register(Credentials credentials) {
        validate(credentials);
        Account account = new Account();
        account.setName(credentials.name());
        account.setPass(encoder.encode(credentials.password()));
        try {
            accounts.insert(account);
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException("此用户名已注册");
        }
        return account;
    }

    public Account login(Credentials credentials) {
        validate(credentials);
        Account account = accounts.selectOne(Wrappers.<Account>lambdaQuery()
                .eq(Account::getName, credentials.name()));
        require(account != null && encoder.matches(credentials.password(), account.getPass()), "用户名或密码错误");
        return account;
    }
}
