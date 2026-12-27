package campus;

import campus.dto.Credentials;
import campus.entity.Account;
import campus.exception.ConflictException;
import campus.mapper.AccountMapper;
import campus.service.AccountService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountServiceTest {
    @Test
    void concurrentRegistrationReturnsSpecificConflict() {
        AccountMapper mapper = mock(AccountMapper.class);
        when(mapper.insert(any(Account.class))).thenThrow(new DuplicateKeyException("unique name"));
        var accounts = new AccountService(mapper, mock(BCryptPasswordEncoder.class));
        var error = assertThrows(ConflictException.class, () ->
                accounts.register(new Credentials("student", "test-password")));
        assertEquals("此用户名已注册", error.getMessage());
    }
}
