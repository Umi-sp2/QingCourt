package campus.controller;

import campus.dto.Credentials;
import campus.entity.Account;
import campus.service.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AccountController {
    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping("/register")
    public Map<String, Boolean> register(@RequestBody Credentials credentials, HttpServletRequest request) {
        return signIn(accounts.register(credentials), request);
    }

    @PostMapping("/login")
    public Map<String, Boolean> login(@RequestBody Credentials credentials, HttpServletRequest request) {
        return signIn(accounts.login(credentials), request);
    }

    private Map<String, Boolean> signIn(Account account, HttpServletRequest request) {
        HttpSession session = request.getSession();
        request.changeSessionId();
        session.setAttribute("uid", account.getId());
        session.setAttribute("name", account.getName());
        return Map.of("ok", true);
    }

    @PostMapping(value = "/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Boolean> logout(HttpSession session) {
        session.invalidate();
        return Map.of("ok", true);
    }
}
