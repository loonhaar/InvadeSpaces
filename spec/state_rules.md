# Reguły przejść pomiędzy stanami rezerwacji

| Stan początkowy | Stan docelowy | Czy dozwolone | Warunki / Opis|
|------|------|------|------|
| Brak | `PENDING` | Tak | Użytkownik przesyła poprawne żądanie o utworzenie rezerwacji. Wybrana przestrzeń (`Space`) istnieje, `startTime` wypada co najmniej `MIN_HOURS_AHEAD` godzin od bieżącego czasu, `endTime` jest późniejsze od startTime co najmniej o `MIN_DURATION` godzin oraz brak konfliktu z istniejącymi rezerwacjami. |
| `PENDING` | `CONFIRMED` | Tak | Rezerwacja ma status `PENDING`, system potwierdził płatność oraz nie upłynął dozwolony czas na potwierdzenie płatności (`ALLOWED_PAYMENT_TIME`). |
| `PENDING` | `CANCELED` | Tak | Rezerwacja ma status `PENDING`. Użytkownik wysyła poprawne żądanie o jej anulowanie lub upłynął dozwolony czas na potwierdzenie płatności (`ALLOWED_PAYMENT_TIME`) |
| `CONFIRMED` | `CANCELED` | Tak | Rezerwacja ma status `CONFIRMED`, użytkownik wysyła poprawne żądanie o jej anulowanie oraz nie upłynął jeszcze czas rozpoczęcia rezerwacji (`startTime`) |
| `CONFIRMED` | `COMPLETED` | Tak | Rezerwacja ma status `CONFIRMED` i bieżący czas osiągnął lub przekroczył `endTime`. |
| `CANCELED` | Dowolny | Nie | Anulowanie to stan końcowy. |
| `COMPLETED` | Dowolny | Nie | Zakończenie to stan końcowy. |
| `PENDING` | `COMPLETED` | Nie | Rezerwacja nie może zostać ukończona bez wcześniejszego potwierdzenia. |
| `CONFIRMED` | `PENDING` | Nie | Rezerwacja po potwierdzeniu płatności nie może powrócić do stanu oczekiwania. |
| Dowolny | Taki sam | Nie | Żadna operacja nie może zmienić stanu rezerwacji na taki stan, w którym już się znajduje. |
