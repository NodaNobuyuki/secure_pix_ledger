# Plan: post-quantum secure-pix-ledger

Every transfer is signed twice, with ECDSA P-256 and with ML-DSA-65 (FIPS 204), and counts as
valid only if both signatures check. There are 14 steps; each fits in one work session and ends
with a green `./mvnw verify` and a commit. The plan belongs to Phase 3 (Evidence) of the roadmap.

Plan written on 2026-12-11 from commit `3df0ae9`.

**Scheduling (decided 2026-12-14):** this is the **first Phase 3 deliverable**, ahead of the
hash-chained audit log. It starts only after Phase 2 passes its Definition of Done. Until then,
only this file and the roadmap line in `README.md` exist.

## How to use it with Claude Code

1. Open Claude Code at the repository root and paste the prompt below.
2. At the end of each step, tick its boxes here and change the step number in the prompt.

```text
Read docs/plans/post-quantum-transfer-signatures.md in full and the ADRs it cites.
Do only Step 1. Before writing code, show me in a few lines what will
change. Follow the project's conventions (hexagonal layout from ADR-0001,
Spotless, integration tests with @IntegrationTest).
When you finish, run ./mvnw verify, tick the step's boxes in this
file and stop. Do not start the next step.
```

## What the code has today

- **Build:** Java 21 (Temurin, pinned in `mise.toml`), Spring Boot 4.1.1, Maven wrapper,
  PostgreSQL 17 with Flyway (migrations `V1` to `V5`), Testcontainers.
- **BouncyCastle is already in `pom.xml`:** `bcprov-jdk18on` 1.86 (property
  `bouncycastle.version`). That version implements ML-DSA, so no new dependency is needed.
- **Java 21 has no native ML-DSA.** Native support (JEP 497) arrived in JDK 24, and the next LTS
  is JDK 25. The plan uses BouncyCastle now and leaves the JDK provider as a future swap behind
  the same interface.
- **No record is signed.** `transfers` stores id, idempotency key, request hash, accounts, amount
  in minor units, status, reason, initiator and date. `ledger_entries` is derived from it.
- **The gap:** `ledger_entries` has triggers that block UPDATE, DELETE and TRUNCATE, and the
  application role only has SELECT and INSERT on `transfers` (ADR-0012). But the schema owner, a
  DBA or a restored backup can still edit `transfers` without a trace. The signatures close that.
- **Pattern to copy:** the JWT keys (ADR-0014) use PEM files in `secrets/`, the script
  `ops/scripts/generate-jwt-keys.sh`, `JwtKeys.load(...)`, the "no key, no start" rule and
  `TestJwtKeys` in tests.
- **Where a transfer is born:** `application/TransferExecutor.execute(...)`, wired in
  `infrastructure/config/ApplicationConfig`. It saves through
  `application/port/TransferRepository.add(TransferResult)`, implemented by
  `infrastructure/persistence/JpaTransferRepository`.
- **Test yardsticks:** `ConcurrentTransfersTests`, `ParallelIdempotencyTests` and
  `LedgerInvariantExtension` (checks the ledger after every integration test).
- **Roadmap:** Phase 2 is in progress, and each phase starts only after the previous one's
  Definition of Done. ADRs 0016 to 0018 are reserved, so this is ADR-0019. Phase 2 Step 5
  (refresh tokens) takes migration `V6`, so this plan's migration uses the next free number when
  it starts; `V6` below is a placeholder.

Paths below are relative to `src/main/java/dev/carlosnobuyuki/bank/` and
`src/test/java/dev/carlosnobuyuki/bank/`, unless they start with another folder.

## Architecture

1. The domain builds the transfer's **canonical bytes** (versioned binary, not JSON).
2. The application calls the **`TransferSigner`** port, which does not know which algorithm is
   behind it (crypto agility).
3. **`HybridSigner`** signs the same bytes with ECDSA P-256 and ML-DSA-65. Suite, keyId and
   format version go into the signed bytes, so nobody can strip one signature and claim the
   record was ECDSA-only.
4. Both signatures go into **`transfer_signatures`** in the same transaction. No transfer exists
   without a signature.
5. **`LedgerVerifier`** checks everything with public keys read from configuration, never from
   the database, and accepts only if both are valid.

## Steps

### Step 1: decision and threat model
- [ ] Create `docs/adr/0019-hybrid-post-quantum-transfer-signatures.md` from
  `docs/adr/0000-template.md`, with the decisions in "Design decisions".
- [ ] Write down what the signatures protect (database edits by someone without the key) and what
  they do not (a compromised application server, deletion of a whole transfer).
- [ ] Add the ADR to the "Architecture decisions" table in `README.md`. (The Phase 3 roadmap line
  already exists, added 2026-12-14; link it to the ADR.)
- **Done when:** someone who reads only the ADR knows what will be built and why.

### Step 2: canonical transfer bytes
- [ ] Create `domain/TransferSigningPayload` (plain Java, no Spring).
- [ ] Format: prefix `secure-pix-ledger/transfer/v1`, then each field with a fixed size or a
  length prefix: UUIDs in 16 bytes, amount as big-endian int64, currency as 3 ASCII bytes,
  `createdAt` as microseconds since the epoch, `initiatedBy` with one byte saying whether it is
  null, `requestHash` as 32 bytes, status and reason with a length prefix.
- [ ] **Truncate `createdAt` to microseconds in the domain, before both signing and saving.**
  PostgreSQL `TIMESTAMPTZ` keeps microseconds and *rounds* anything finer, while a Java `Instant`
  from the clock can carry nanoseconds. Signing the in-memory value would make about half of the
  stored transfers fail verification after a round trip.
- [ ] Leave room for suite, keyId and version, which Step 6 adds.
- **Tests:** `domain/TransferSigningPayloadTest` with a golden vector (fixed hex in the test);
  changing any field changes the bytes; null and non-null initiator differ; the same transfer
  always gives the same bytes; a `createdAt` with nanoseconds gives the same bytes as its
  microsecond truncation, and survives a database round trip unchanged.

### Step 3: signing port
- [ ] Create in `application/port/`: `TransferSigner`, `TransferSignatureVerifier`, the enum
  `SignatureSuite` and the record `TransferSignature` (suite, keyId, `ecdsaSig`, `mldsaSig`,
  `origin`, `signedAt`).
- [ ] Create an in-memory fake for application tests.
- **Tests:** an abstract contract class (`SignerContractTest`) that signs and verifies, rejects a
  tampered byte and rejects a wrong key. Every implementation extends it.

### Step 4: ECDSA P-256 adapter
- [ ] Create `infrastructure/crypto/EcdsaP256Signer` with the JDK's own `SHA256withECDSA`.
- **Tests:** `infrastructure/crypto/EcdsaP256SignerTest` extends the contract; a truncated
  signature is rejected; DER size between 70 and 72 bytes.

### Step 5: ML-DSA-65 adapter
- [ ] Create `infrastructure/crypto/MlDsaSigner` with `Signature.getInstance("ML-DSA-65",
  provider)`, passing a `BouncyCastleProvider` instance without registering it globally.
- **Tests:** `infrastructure/crypto/MlDsaSignerTest` extends the contract; signature of exactly
  3,309 bytes; public key of 1,952 bytes; an ML-DSA-44 key is refused when the suite asks for 65.

### Step 6: hybrid composition
- [ ] Create `infrastructure/crypto/HybridSigner`, which signs with both and accepts only if both
  verifications pass (AND rule, fail closed: an exception counts as invalid).
- [ ] Include suite, keyId and version in the signed bytes.
- **Tests:** `infrastructure/crypto/HybridSignerTest` with the matrix of four combinations (valid
  only with both good), a removed signature, signatures swapped between two transfers, a
  downgraded suite in the metadata. All must fail.

### Step 7: signing keys
- [ ] Create `ops/scripts/generate-ledger-signing-keys.sh`. OpenSSL 3.5 and later generate
  ML-DSA (`openssl genpkey -algorithm ML-DSA-65`); the development machine has OpenSSL 4.1.1, so
  no Java fallback is needed. CI images must have OpenSSL 3.5 or later too.
- [ ] Create `infrastructure/crypto/LedgerSigningKeys` and `LedgerSigningProperties` on the model
  of `JwtKeys` and `JwtProperties`, with `LEDGER_SIGNING_*_PATH` in `application.properties`,
  `.env.example` and `docker-compose.yml` (read-only mount).
- [ ] keyId = hex SHA-256 of the public key. Without keys, the application does not start.
- **Tests:** the application fails to start without the keys; a wrong key type is refused;
  `TestSigningKeys` generates a fresh pair per context, like `TestJwtKeys`.

### Step 8: migration V6
- [ ] Create `src/main/resources/db/migration/V6__transfer_signatures.sql` (next free number, see
  "Roadmap" above) with the table from "Storage format", insert-only triggers (copy
  `reject_ledger_entry_change` from `V1`) and `GRANT SELECT, INSERT` to `"${app_role}"`.
- [ ] Create `infrastructure/persistence/TransferSignatureEntity` and the JPA repository.
- **Tests:** `infrastructure/SchemaConstraintsTests` (valid size, suite and origin; UPDATE,
  DELETE and TRUNCATE blocked); `infrastructure/LeastPrivilegeTests` (the application role cannot
  delete or change signatures); `infrastructure/persistence/JpaRepositoriesTests` (round trip).

### Step 9: sign every transfer
- [ ] Inject `TransferSigner` into `TransferExecutor` (through `ApplicationConfig`) and sign after
  `Transfer.execute(...)`, before the commit, for completed transfers, rejected ones and deposits.
- [ ] Save the signature in `TransferRepository.add(...)` / `JpaTransferRepository`.
- [ ] An idempotent replay does not sign again.
- **Tests:** every transfer has exactly one signature; `LedgerInvariantExtension` also verifies
  every signature after each integration test; `ParallelIdempotencyTests` still ends with one
  transfer and one signature; `application/TransferServiceTests` covers the rejected case.

### Step 10: measure the cost
- [ ] Measure signing time (a simple loop or JMH) and the total time of `ConcurrentTransfersTests`
  before and after.
- [ ] Record the numbers in ADR-0019.
- **Done when:** the concurrency suites pass without `lock_timeout`. If it shows up, move to the
  asynchronous sealer described in "When to sign".

### Step 11: verifier and tamper test
- [ ] Create `application/LedgerVerifier` and a scheduled job that verifies new transfers.
- [ ] Publish the metric `ledger_signature_invalid_total` to Prometheus.
- **Tests:** connected as the schema owner, change a transfer's `amount_minor` and check that the
  verifier points at exactly that id; do the same with one byte of a signature; document in the
  test that deleting a whole transfer is still not detected (Phase 3).

### Step 12: key rotation
- [ ] A list of trusted public keys in configuration, one active key for signing, retired keys
  that keep verifying.
- **Tests:** an old signature verifies after rotation; a new signature uses the new key; an
  unknown keyId is invalid.

### Step 13: old records
- [ ] A command that signs unsigned transfers in batches, with `origin = 'BACKFILL'`, idempotently.
- [ ] The verifier refuses `BACKFILL` on transfers created after the cutoff date.
- **Tests:** running it twice duplicates nothing; the cutoff rule works.

### Step 14: documentation
- [ ] A new row in the "What the ledger guarantees" table of `README.md`, with the test that
  proves it.
- [ ] ADR-0019 as Accepted, with the numbers from Step 10.
- **Done when:** someone clones the repository, generates the keys, starts the stack and sees a
  tampering detected by following only the README.

## Design decisions

### ML-DSA level
ML-DSA-65 (NIST category 3).

| Parameter set | NIST category | Public key (bytes) | Signature (bytes) |
|---|---|---|---|
| ML-DSA-44 | 2 | 1,312 | 2,420 |
| ML-DSA-65 | 3 | 1,952 | 3,309 |
| ML-DSA-87 | 5 | 2,592 | 4,627 |
| ECDSA P-256 | no quantum protection | 64 | about 72 (DER) |

That is about 3.4 KB more per transfer, around 3.4 GB per million.

### Classical partner
ECDSA P-256, the most common in banking HSMs and in the IETF composite signatures draft
(`draft-ietf-lamps-pq-composite-sigs`). Ed25519 would be simpler, and the interface allows
swapping. ECDSA malleability does not matter, because the signature is never used as an
identifier.

### What to sign
One signature per transfer. Ledger entries are derived from it, and the verifier checks that they
match the signed fields. Rejected transfers are signed too, because a replay returns the stored
rejection.

### Storage format
A table of its own, with the two signatures in separate columns: each algorithm can be verified
on its own, the database can enforce size limits, and a transfer can hold more than one signature
during a rotation.

```sql
CREATE TABLE transfer_signatures (
    transfer_id     UUID        NOT NULL,
    key_id          CHAR(64)    NOT NULL,  -- hex SHA-256 of the composite public key
    suite           VARCHAR(32) NOT NULL,  -- 'ECDSA_P256_ML_DSA_65'
    payload_version SMALLINT    NOT NULL,
    ecdsa_sig       BYTEA       NOT NULL,
    mldsa_sig       BYTEA       NOT NULL,
    origin          VARCHAR(16) NOT NULL,  -- 'INLINE' or 'BACKFILL'
    signed_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT transfer_signatures_pk PRIMARY KEY (transfer_id, key_id),
    CONSTRAINT transfer_signatures_transfer_fk FOREIGN KEY (transfer_id) REFERENCES transfers (id),
    CONSTRAINT transfer_signatures_suite_valid CHECK (suite IN ('ECDSA_P256_ML_DSA_65')),
    CONSTRAINT transfer_signatures_mldsa_len CHECK (octet_length(mldsa_sig) = 3309),
    CONSTRAINT transfer_signatures_origin_valid CHECK (origin IN ('INLINE', 'BACKFILL'))
);
```

### Trusted public keys
In configuration (files mounted like the JWT keys), never only in the database: whoever edits a
transfer could also replace a public key stored in the database and re-sign everything. The
database stores only the keyId.

### Verification
AND rule and fail closed. Suite, keyId and version inside the signed bytes prevent downgrades.
After the cutoff date, only `INLINE` is valid.

### When to sign
Inside the transaction, right before the commit, so a transfer never exists without a signature.
The cost is holding the locks a little longer. If Step 10 shows it matters, the alternative is an
asynchronous sealer (an outbox that signs right after the commit), which trades "always signed"
for "signed within a few seconds".

### Old records
There is only synthetic development data. The `V5` pattern (ask for `docker compose down -v`)
would work, but the Step 13 backfill teaches more. A backfill signature attests the state on the
backfill date, not at creation, and `origin` makes that explicit.

### Java 21 and the future
Stay on Java 21 with BouncyCastle. On JDK 25, the native provider comes in as another
implementation of the same port, and the contract tests prove they behave the same.

## Risks

| Risk | What happens | Mitigation |
|---|---|---|
| Locks held longer | More 503s from `lock_timeout` under load | Step 10 measures; asynchronous sealer as plan B |
| Ambiguous or accidentally changed canonical format | Old signatures stop verifying | Golden vector, version in the payload, never edit a published format |
| Timestamp precision mismatch | Signatures fail after a database round trip | Truncate `createdAt` to microseconds before signing and saving (Step 2) |
| Trusted public key read from the database | An attacker re-signs everything | Trusted keys only in configuration |
| One signature removed | Record downgraded to ECDSA only | Suite in the signed bytes and the AND rule |
| Whole transfer deleted | The signature does not notice | Phase 3 hash chain, sealed by the same `HybridSigner` |
| Compromised application server | It signs whatever it wants | Out of scope; in the real world, the key lives in an HSM |
| Private key leak | Forgeable signatures | `secrets/` outside git, read-only mount, rotation |
| BouncyCastle dependency | CVE or API change | Pinned version (ADR-0004), Dependency-Check, contract tests |
| Delaying Phase 2 | Roadmap out of order | Decided: first Phase 3 deliverable, after Phase 2's Definition of Done |

## For a finance backend interview

- **The problem:** elliptic-curve and RSA signatures can be forged by a large quantum computer,
  and financial records live for years. NIST, in a 2024 draft (NIST IR 8547), proposes retiring
  those algorithms between 2030 and 2035.
- **Why hybrid:** ML-DSA is new and may have implementation flaws; ECDSA has decades of analysis
  but does not resist a quantum attack. With both, an attacker must break both.
- **Crypto agility:** the algorithm sits behind a port with contract tests, so changing provider
  or level does not touch the ledger.
- **Engineering details:** canonical bytes with a golden vector, trusted keys outside the
  database, downgrade protection, insert-only enforced by the database and the least-privilege
  role.
- **Measured cost:** 3.4 KB per transfer and the effect on lock time, with the numbers from
  Step 10.
- **Accepted limits:** detects edits, not deletions, and does not protect against the server
  itself being compromised.

## Open points

- ~~After Phase 2's Definition of Done, or as the first Phase 3 deliverable?~~ Both: the first
  Phase 3 deliverable, which starts after Phase 2's Definition of Done (2026-12-14).
- ~~Is the local OpenSSL 3.5 or newer?~~ Yes, 4.1.1. Step 7 uses `openssl genpkey`.
- The sizes come from FIPS 204. The IETF draft and NIST IR 8547 may still change.
