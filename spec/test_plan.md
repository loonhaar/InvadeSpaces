# Plan testów

# 1. Model stanów i operacji

## 1.1. Stany

| Symbol | Stan | Rodzaj |
|--------|------|--------|
| `BRAK` | Brak (rezerwacja nie istnieje) | stan początkowy |
| `P` | `PENDING` | pośredni |
| `CF` | `CONFIRMED` | pośredni |
| `CA` | `CANCELED` | końcowy |
| `CO` | `COMPLETED` | końcowy |

## 1.2. Operacje (zdarzenia)

| Symbol | Operacja | Wywołanie w systemie |
|--------|----------|----------------------|
| `O1` | Utworzenie rezerwacji | `POST /rsvs` |
| `O2` | Ustawienie statusu `PENDING` | `PATCH /rsvs/{id}/status?status=PENDING` lub `PUT /rsvs/{id}` ze `status=PENDING` |
| `O3` | Potwierdzenie płatności | `PATCH /rsvs/{id}/status?status=CONFIRMED` lub `PUT` ze `status=CONFIRMED` |
| `O4` | Anulowanie przez użytkownika | `PATCH /rsvs/{id}/status?status=CANCELED` lub `PUT` ze `status=CANCELED` |
| `O5` | Zakończenie rezerwacji | `PATCH /rsvs/{id}/status?status=COMPLETED` lub `PUT` ze `status=COMPLETED` |
| `O6` | Upływ `ALLOWED_PAYMENT_TIME` | zdarzenie systemowe (zegar) |

## 1.3. Warunki (dozory) użyte w tablicy

| Symbol | Warunek |
|--------|---------|
| `g1` | `Space` istnieje, `startTime > now + MIN_HOURS_AHEAD`, `endTime > startTime + MIN_DURATION`, brak konfliktu z innymi rezerwacjami |
| `g2` | płatność potwierdzona i `now < createdAt + ALLOWED_PAYMENT_TIME` |
| `g3` | `now < startTime` |
| `g4` | `now >= endTime` |

# 2. Tablica przejść

Pełna tablica: stan bieżący x operacja. `TAK` oznacza przejście dozwolone (z podanym stanem docelowym), `NIE` przejście niedozwolone, `-` brak efektu (zdarzenie nie dotyczy danego stanu).

| Stan \ Operacja | `O1` utwórz | `O2` -> `PENDING` | `O3` -> `CONFIRMED` | `O4` -> `CANCELED` | `O5` -> `COMPLETED` | `O6` timeout płatności |
|---|---|---|---|---|---|---|
| `BRAK` | TAK -> `P` [g1]<br>NIE [!g1] | NIE (brak rekordu) | NIE (brak rekordu) | NIE (brak rekordu) | NIE (brak rekordu) | - |
| `P` | - (tworzy nową rezerwację) | NIE ten sam stan | TAK -> `CF` [g2]<br>NIE [!g2] | TAK -> `CA` | NIE pominięcie potwierdzenia | TAK -> `CA` |
| `CF` | - | NIE cofnięcie | NIE ten sam stan | TAK -> `CA` [g3]<br>NIE [!g3] | TAK -> `CO` [g4]<br>NIE [!g4] | - |
| `CA` | - | NIE stan końcowy | NIE stan końcowy | NIE ten sam stan | NIE stan końcowy | - |
| `CO` | - | NIE stan końcowy | NIE stan końcowy | NIE stan końcowy | NIE ten sam stan | - |

## 2.1. Macierz stan -> stan (4 x 4 = 16 par)

| Z \ Do | `PENDING` | `CONFIRMED` | `CANCELED` | `COMPLETED` |
|---|---|---|---|---|
| `PENDING` | NIE (KR-1) | TAK T2 | TAK T3, T4 | NIE (KR-4) |
| `CONFIRMED` | NIE (KR-5) | NIE (KR-1) | TAK T5 | TAK T6 |
| `CANCELED` | NIE (KR-2) | NIE (KR-2) | NIE (KR-1) | NIE (KR-2) |
| `COMPLETED` | NIE (KR-3) | NIE (KR-3) | NIE (KR-3) | NIE (KR-1) |

Podsumowanie: 4 pary dozwolone (+ utworzenie `BRAK -> PENDING`), 12 par niedozwolonych (4 do tego samego stanu, 8 do innego stanu).

# 3. Przejścia dozwolone

| ID | Przejście | Operacja | Warunek |
|----|-----------|----------|---------|
| T1 | `BRAK -> PENDING` | `O1` | `g1` |
| T2 | `PENDING -> CONFIRMED` | `O3` | `g2` |
| T3 | `PENDING -> CANCELED` | `O4` | brak dodatkowych |
| T4 | `PENDING -> CANCELED` | `O6` | upłynął `ALLOWED_PAYMENT_TIME` |
| T5 | `CONFIRMED -> CANCELED` | `O4` | `g3` |
| T6 | `CONFIRMED -> COMPLETED` | `O5` | `g4` |

# 4. Przejścia niedozwolone - klasy równoważności

| Klasa | Opis | Reprezentanci (pary stanów / sytuacje) | Oczekiwany rezultat |
|-------|------|----------------------------------------|---------------------|
| KR-1 | Przejście do tego samego stanu | `P->P`, `CF->CF`, `CA->CA`, `CO->CO` | `IllegalStateException` ("already has status"), HTTP `400` |
| KR-2 | Wyjście ze stanu końcowego `CANCELED` | `CA->P`, `CA->CF`, `CA->CO` | `IllegalStateException` ("final state"), HTTP `400` |
| KR-3 | Wyjście ze stanu końcowego `COMPLETED` | `CO->P`, `CO->CF`, `CO->CA` | `IllegalStateException` ("final state"), HTTP `400` |
| KR-4 | Pominięcie potwierdzenia | `P->CO` | `IllegalStateException` ("Invalid transition"), HTTP `400` |
| KR-5 | Cofnięcie do stanu oczekiwania | `CF->P` | `IllegalStateException` ("Invalid transition"), HTTP `400` |
| KR-6 | Dozwolona krawędź, niespełniony warunek | `CF->CA` gdy `now >= startTime`; `CF->CO` gdy `now < endTime`; `P->CF` po upływie `ALLOWED_PAYMENT_TIME` | `IllegalStateException`, HTTP `400` |
| KR-7 | Utworzenie z niepoprawnymi danymi (`!g1`) | `startTime <= now + 2h`; `endTime <= startTime + 1h`; `null` w czasie; nieistniejący `Space`; konflikt terminów | `IllegalArgumentException`, HTTP `400`, rekord nie powstaje |
| KR-8 | Niepoprawny stan docelowy | `status` = `null` / brak parametru / wartość spoza enuma (np. `FOO`) | `IllegalArgumentException` lub błąd konwersji Springa, HTTP `400` |
| KR-9 | Operacja na nieistniejącej rezerwacji | dowolne `O2`-`O5` dla nieistniejącego `id` | `RuntimeException` ("No reservation found"), HTTP `404` |

## 4.1. Wspólne oczekiwania dla każdej niedozwolonej operacji

1. System zwraca kod błędu (`400` dla KR-1 - KR-8, `404` dla KR-9), bez treści rezerwacji w odpowiedzi.
2. Status rezerwacji pozostaje niezmieniony: kolejne `GET /rsvs/{id}` zwraca ten sam `status` co przed operacją.
3. Pozostałe pola (`startTime`, `endTime`, `space`) pozostają niezmienione, również przy próbie przez `PUT`.
4. W testach jednostkowych: `reservationRepository.save(...)` nie zostaje wywołane (`verify(repo, never()).save(any())`).
5. Dla KR-7 liczba rekordów w tabeli `Reservation` nie rośnie.

# 5. Przypadki testowe - przejścia dozwolone

Notacja czasu: `now` to bieżący czas w strefie `Europe/Stockholm`.

| ID | Przejście | Warunki wstępne | Kroki | Oczekiwany wynik |
|----|-----------|-----------------|-------|------------------|
| TC-01 | T1 | Istnieje `Space` o `id=1`; brak kolidujących rezerwacji | `POST /rsvs` z `startTime = now + 3h`, `endTime = now + 5h`, `space.id = 1` | `201 Created`; odpowiedź zawiera nadane `id` i `status = PENDING`; rekord istnieje w bazie |
| TC-02 | T2 | Rezerwacja `R` w stanie `PENDING`, utworzona przed chwilą (w oknie `ALLOWED_PAYMENT_TIME`) | `PATCH /rsvs/{R}/status?status=CONFIRMED` | `200 OK`; `status = CONFIRMED`; `GET` potwierdza zmianę |
| TC-03 | T3 | Rezerwacja `R` w stanie `PENDING` | `PATCH /rsvs/{R}/status?status=CANCELED` | `200 OK`; `status = CANCELED` |
| TC-04 | T4 | Rezerwacja `R` w stanie `PENDING`; zegar przesunięty o `ALLOWED_PAYMENT_TIME + 1 min` | Uruchomienie mechanizmu wygaszania nieopłaconych rezerwacji | `status = CANCELED` bez działania użytkownika |
| TC-05 | T5 | Rezerwacja `R` w stanie `CONFIRMED`, `startTime = now + 3h` | `PATCH /rsvs/{R}/status?status=CANCELED` | `200 OK`; `status = CANCELED` |
| TC-06 | T6 | Rezerwacja `R` w stanie `CONFIRMED`, `endTime = now - 1 min` | `PATCH /rsvs/{R}/status?status=COMPLETED` | `200 OK`; `status = COMPLETED` |
| TC-07 | T2 przez `PUT` | Rezerwacja `R` w stanie `PENDING` | `PUT /rsvs/{R}` z poprawnymi czasami i `status = CONFIRMED` | `200 OK`; zaktualizowane czasy i `status = CONFIRMED` |

## 5.1. Wartości brzegowe warunków

| ID | Warunek | Dane | Oczekiwany wynik |
|----|---------|------|------------------|
| TC-08 | `g3` (anulowanie) | `CONFIRMED`, `now = startTime - 1 s` | `200`, `CANCELED` |
| TC-09 | `!g3` | `CONFIRMED`, `now = startTime` | `400`, stan `CONFIRMED` bez zmian |
| TC-10 | `g4` (zakończenie) | `CONFIRMED`, `now = endTime` | `200`, `COMPLETED` |
| TC-11 | `!g4` | `CONFIRMED`, `now = endTime - 1 s` | `400`, stan `CONFIRMED` bez zmian |
| TC-12 | `g1` - wyprzedzenie | `startTime = now + 2h + 1 s` | `201`, `PENDING` |
| TC-13 | `!g1` - wyprzedzenie | `startTime = now + 2h` | `400`, rekord nie powstaje (AC-02) |
| TC-14 | `g1` - czas trwania | `endTime = startTime + 1h + 1 s` | `201`, `PENDING` |
| TC-15 | `!g1` - czas trwania | `endTime = startTime + 1h` | `400`, rekord nie powstaje (AC-03) |
| TC-16 | `g2` - okno płatności | `PENDING`, `now = createdAt + ALLOWED_PAYMENT_TIME - 1 s` | `200`, `CONFIRMED` |
| TC-17 | `!g2` - okno płatności | `PENDING`, `now = createdAt + ALLOWED_PAYMENT_TIME` | `400`, stan nie przechodzi do `CONFIRMED` |

# 6. Przypadki testowe - przejścia niedozwolone

Dla każdej klasy co najmniej jeden reprezentant; klasy KR-1 - KR-3 warto pokryć w całości testem parametryzowanym (`@ParameterizedTest` + `@MethodSource`), ponieważ zawierają tylko 10 par.

| ID | Klasa | Stan wstępny | Operacja | Oczekiwany wynik | Stan po operacji |
|----|-------|--------------|----------|------------------|------------------|
| TC-20 | KR-1 | `PENDING` | -> `PENDING` | `400`, "already has status PENDING" | `PENDING` |
| TC-21 | KR-1 | `CONFIRMED` | -> `CONFIRMED` | `400` | `CONFIRMED` |
| TC-22 | KR-1 | `CANCELED` | -> `CANCELED` | `400` | `CANCELED` |
| TC-23 | KR-1 | `COMPLETED` | -> `COMPLETED` | `400` | `COMPLETED` |
| TC-24 | KR-2 | `CANCELED` | -> `PENDING` / `CONFIRMED` / `COMPLETED` (parametryzowany) | `400`, "final state" | `CANCELED` |
| TC-25 | KR-3 | `COMPLETED` | -> `PENDING` / `CONFIRMED` / `CANCELED` (parametryzowany) | `400`, "final state" | `COMPLETED` |
| TC-26 | KR-4 | `PENDING`, `endTime` w przeszłości | -> `COMPLETED` | `400`, "Invalid transition" | `PENDING` |
| TC-27 | KR-5 | `CONFIRMED` | -> `PENDING` | `400`, "Invalid transition" | `CONFIRMED` |
| TC-28 | KR-6 | `CONFIRMED`, `startTime = now - 1h`, `endTime = now + 1h` | -> `CANCELED` | `400`, "after start time has elapsed" | `CONFIRMED` |
| TC-29 | KR-6 | `CONFIRMED`, `endTime = now + 1h` | -> `COMPLETED` | `400`, "before end time" | `CONFIRMED` |
| TC-30 | KR-6 | `PENDING`, upłynął `ALLOWED_PAYMENT_TIME` | -> `CONFIRMED` | `400` | `PENDING` lub `CANCELED` (jeśli wygaszanie już zadziałało) - nigdy `CONFIRMED` |
| TC-31 | KR-7 | - | `POST /rsvs` z `startTime = now + 1h` | `400` | rezerwacja nie istnieje |
| TC-32 | KR-7 | - | `POST /rsvs` z `endTime = startTime + 30 min` | `400` | rezerwacja nie istnieje |
| TC-33 | KR-7 | - | `POST /rsvs` z `startTime = null` | `400` | rezerwacja nie istnieje |
| TC-34 | KR-7 | - | `POST /rsvs` z `space.id = 9999` | `400` | rezerwacja nie istnieje |
| TC-35 | KR-7 | Istnieje `CONFIRMED` dla `Space 1` w `[t, t+2h]` | `POST /rsvs` dla `Space 1` w `[t+1h, t+3h]` | `400` | nowa rezerwacja nie istnieje, istniejąca bez zmian |
| TC-36 | KR-8 | `PENDING` | `PATCH ...?status=FOO` | `400` | `PENDING` |
| TC-37 | KR-8 | `PENDING` | `PATCH /rsvs/{id}/status` bez parametru | `400` | `PENDING` |
| TC-38 | KR-8 | `PENDING` | `PUT /rsvs/{id}` z `status = null` | `400` | `PENDING`, czasy i `space` bez zmian |
| TC-39 | KR-9 | brak rekordu `id = 9999` | `PATCH /rsvs/9999/status?status=CONFIRMED` | `404` | - |
| TC-40 | KR-5 przez `PUT` | `CONFIRMED`, czasy `A` | `PUT` z nowymi poprawnymi czasami `B` i `status = PENDING` | `400` | `CONFIRMED`, czasy nadal `A` (brak częściowej aktualizacji) |

# 7. Scenariusze sekwencyjne

## S-1. Pełny cykl życia: utworzenie -> potwierdzenie -> zakończenie

| Krok | Akcja | Oczekiwany wynik | Stan |
|------|-------|------------------|------|
| 1 | `POST /rsvs` (`startTime = now + 3h`, `endTime = now + 5h`) | `201` | `PENDING` |
| 2 | `PATCH status=COMPLETED` | `400` (KR-4) | `PENDING` |
| 3 | `PATCH status=CONFIRMED` | `200` | `CONFIRMED` |
| 4 | `PATCH status=COMPLETED` (zegar: `now + 4h`, przed `endTime`) | `400` (KR-6) | `CONFIRMED` |
| 5 | Zegar: `now + 5h` (= `endTime`); `PATCH status=COMPLETED` | `200` | `COMPLETED` |
| 6 | `PATCH status=CANCELED` | `400` (KR-3) | `COMPLETED` |

Pokrywa: T1, T2, T6, KR-4, KR-6, KR-3.

## S-2. Anulowanie potwierdzonej rezerwacji i próby ponownego użycia

| Krok | Akcja | Oczekiwany wynik | Stan |
|------|-------|------------------|------|
| 1 | `POST /rsvs` (`startTime = now + 3h`) | `201` | `PENDING` |
| 2 | `PATCH status=CONFIRMED` | `200` | `CONFIRMED` |
| 3 | `PATCH status=CONFIRMED` | `400` (KR-1) | `CONFIRMED` |
| 4 | `PATCH status=PENDING` | `400` (KR-5) | `CONFIRMED` |
| 5 | `PATCH status=CANCELED` (przed `startTime`) | `200` | `CANCELED` |
| 6 | `PATCH status=CONFIRMED` | `400` (KR-2) | `CANCELED` |
| 7 | `PATCH status=CANCELED` | `400` (KR-1) | `CANCELED` |

Pokrywa: T1, T2, T5, KR-1, KR-5, KR-2.

## S-3. Brak płatności w wyznaczonym czasie

| Krok | Akcja | Oczekiwany wynik | Stan |
|------|-------|------------------|------|
| 1 | `POST /rsvs` | `201` | `PENDING` |
| 2 | Zegar: `+ ALLOWED_PAYMENT_TIME + 1 min`; uruchomienie wygaszania | - | `CANCELED` |
| 3 | `PATCH status=CONFIRMED` (spóźniona płatność) | `400` (KR-2) | `CANCELED` |
| 4 | `POST /rsvs` z tym samym `Space` i terminem | `201` - termin jest znów wolny | nowa rezerwacja `PENDING` |

Pokrywa: T1, T4, KR-2, zwolnienie terminu po anulowaniu.

## S-4. Zbyt późne anulowanie

| Krok | Akcja | Oczekiwany wynik | Stan |
|------|-------|------------------|------|
| 1 | `POST /rsvs`, następnie `PATCH status=CONFIRMED` | `201`, `200` | `CONFIRMED` |
| 2 | Zegar: `startTime + 10 min`; `PATCH status=CANCELED` | `400` (KR-6) | `CONFIRMED` |
| 3 | Zegar: `endTime`; `PATCH status=COMPLETED` | `200` | `COMPLETED` |

Pokrywa: T1, T2, T6, KR-6.
