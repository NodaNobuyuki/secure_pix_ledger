package dev.carlosnobuyuki.bank.application.auth;

import dev.carlosnobuyuki.bank.application.port.UserRepository;
import dev.carlosnobuyuki.bank.domain.auth.User;
import dev.carlosnobuyuki.bank.domain.auth.Username;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class InMemoryUsers implements UserRepository {

  private final Map<UUID, User> byId = new HashMap<>();
  int lookups;

  /** Also replaces a user with the same id, so tests can change a role. */
  @Override
  public void add(User user) {
    byId.put(user.id(), user);
  }

  @Override
  public boolean existsByUsername(Username username) {
    return byId.values().stream().anyMatch(user -> user.username().equals(username));
  }

  @Override
  public Optional<User> findByUsername(Username username) {
    lookups++;
    return byId.values().stream().filter(user -> user.username().equals(username)).findFirst();
  }

  @Override
  public Optional<User> findById(UUID id) {
    return Optional.ofNullable(byId.get(id));
  }
}
