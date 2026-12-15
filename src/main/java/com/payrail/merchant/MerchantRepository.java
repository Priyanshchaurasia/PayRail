package com.payrail.merchant;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data writes the SQL for these methods from their names. */
public interface MerchantRepository extends JpaRepository<Merchant, UUID> {

    Optional<Merchant> findByEmailIgnoreCase(String email);

    Optional<Merchant> findByApiKeyPrefix(String apiKeyPrefix);

    boolean existsByEmailIgnoreCase(String email);
}
