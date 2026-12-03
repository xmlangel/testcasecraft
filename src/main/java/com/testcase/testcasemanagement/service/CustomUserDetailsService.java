// src/main/java/com/testcase/testcasemanagement/service/CustomUserDetailsService.java
package com.testcase.testcasemanagement.service;

import lombok.extern.slf4j.Slf4j;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.UserRepository;
import java.util.Collection;
import java.util.Collections;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class CustomUserDetailsService implements UserDetailsService {

  private final UserRepository userRepository;

  public CustomUserDetailsService(UserRepository userRepository) {
    this.userRepository = userRepository;
  }

  @Override
  public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
    User user =
        userRepository
            .findByUsername(username)
            .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));

    // ICT-169: 비활성화된 사용자 로그인 방지
    if (!user.getIsActive()) {
      log.info("SECURITY - Login attempt by inactive user: " + username);
      throw new org.springframework.security.authentication.DisabledException(
          "User account is disabled: " + username);
    }

    return new org.springframework.security.core.userdetails.User(
        user.getUsername(),
        user.getPassword(),
        user.getIsActive(), // enabled - ICT-169: 계정 활성화 상태 반영
        true, // accountNonExpired
        true, // credentialsNonExpired
        true, // accountNonLocked
        getAuthorities(user.getRole()));
  }

  private Collection<? extends GrantedAuthority> getAuthorities(String role) {
    return Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role));
  }
}
