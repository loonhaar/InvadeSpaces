package dev.me.InvadeSpaces;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.me.InvadeSpaces.entity.Reservation;
import dev.me.InvadeSpaces.entity.Space;
import dev.me.InvadeSpaces.model.ReservationStatus;
import dev.me.InvadeSpaces.repository.ReservationRepository;
import dev.me.InvadeSpaces.service.ReservationService;

@ExtendWith(MockitoExtension.class)
class ReservationServiceStatusTests {

	private static final ZoneId TIME_ZONE = ZoneId.of("Europe/Stockholm");
	private static final Long ID = 1L;

	@Mock
	private ReservationRepository reservationRepository;

	@InjectMocks
	private ReservationService reservationService;

	private static LocalDateTime now() {
		return ZonedDateTime.now(TIME_ZONE).toLocalDateTime();
	}

	private static Reservation futureReservation(ReservationStatus status) {
		return new Reservation(ID, now().plusHours(3), now().plusHours(5), new Space(1L, "Wasabi", 14), status);
	}

	private static Reservation ongoingReservation(ReservationStatus status) {
		return new Reservation(ID, now().minusHours(1), now().plusHours(1), new Space(1L, "Wasabi", 14), status);
	}

	private static Reservation pastReservation(ReservationStatus status) {
		return new Reservation(ID, now().minusHours(3), now().minusHours(1), new Space(1L, "Wasabi", 14), status);
	}

	private void givenStored(Reservation reservation) {
		when(reservationRepository.findById(ID)).thenReturn(Optional.of(reservation));
	}

	private void assertRejectedWithoutSaving(Reservation reservation, ReservationStatus expectedStatus) {
		assertEquals(expectedStatus, reservation.getStatus());
		verify(reservationRepository, never()).save(any());
	}

	// Przejścia dozwolone

	@Nested
	@DisplayName("Przejścia dozwolone")
	class AllowedTransitions {

		@Test
		@DisplayName("BRAK -> PENDING: nowa rezerwacja z poprawnymi danymi dostaje status PENDING i jest zapisana")
		void newReservationStartsAsPending() {
			Reservation created = reservationService.addReservation(
				null, now().plusHours(3), now().plusHours(5), new Space(1L, "Wasabi", 14));

			assertEquals(ReservationStatus.PENDING, created.getStatus());
			ArgumentCaptor<Reservation> saved = ArgumentCaptor.forClass(Reservation.class);
			verify(reservationRepository).save(saved.capture());
			assertEquals(ReservationStatus.PENDING, saved.getValue().getStatus());
		}

		@Test
		@DisplayName("PENDING -> CONFIRMED: potwierdzenie płatności zmienia status i zapisuje rezerwację")
		void pendingCanBeConfirmed() {
			Reservation reservation = futureReservation(ReservationStatus.PENDING);
			givenStored(reservation);

			Reservation result = reservationService.changeStatus(ID, ReservationStatus.CONFIRMED);

			assertEquals(ReservationStatus.CONFIRMED, result.getStatus());
			verify(reservationRepository).save(reservation);
		}

		@Test
		@DisplayName("PENDING -> CANCELED: użytkownik może anulować oczekującą rezerwację")
		void pendingCanBeCanceled() {
			Reservation reservation = futureReservation(ReservationStatus.PENDING);
			givenStored(reservation);

			Reservation result = reservationService.changeStatus(ID, ReservationStatus.CANCELED);

			assertEquals(ReservationStatus.CANCELED, result.getStatus());
			verify(reservationRepository).save(reservation);
		}

		@Test
		@DisplayName("CONFIRMED -> CANCELED: anulowanie przed startTime jest dozwolone")
		void confirmedCanBeCanceledBeforeStart() {
			Reservation reservation = futureReservation(ReservationStatus.CONFIRMED);
			givenStored(reservation);

			Reservation result = reservationService.changeStatus(ID, ReservationStatus.CANCELED);

			assertEquals(ReservationStatus.CANCELED, result.getStatus());
			verify(reservationRepository).save(reservation);
		}

		@Test
		@DisplayName("CONFIRMED -> COMPLETED: zakończenie po endTime jest dozwolone")
		void confirmedCanBeCompletedAfterEnd() {
			Reservation reservation = pastReservation(ReservationStatus.CONFIRMED);
			givenStored(reservation);

			Reservation result = reservationService.changeStatus(ID, ReservationStatus.COMPLETED);

			assertEquals(ReservationStatus.COMPLETED, result.getStatus());
			verify(reservationRepository).save(reservation);
		}

		@Test
		@DisplayName("PENDING -> CONFIRMED przez updateReservation: zmienia status i czasy, zapisuje rezerwację")
		void updateCanConfirmPendingReservation() {
			Reservation reservation = futureReservation(ReservationStatus.PENDING);
			givenStored(reservation);
			LocalDateTime newStart = now().plusHours(4);
			LocalDateTime newEnd = now().plusHours(6);

			Reservation result = reservationService.updateReservation(
				ID, newStart, newEnd, reservation.getSpace(), ReservationStatus.CONFIRMED);

			assertEquals(ReservationStatus.CONFIRMED, result.getStatus());
			assertEquals(newStart, result.getStartTime());
			assertEquals(newEnd, result.getEndTime());
			verify(reservationRepository).save(reservation);
		}
	}

	// Przejścia niedozwolone

	@Nested
	@DisplayName("Przejścia niedozwolone")
	class ForbiddenTransitions {

		@ParameterizedTest(name = "{0} -> {0} jest odrzucane")
		@EnumSource(ReservationStatus.class)
		@DisplayName("Zmiana na ten sam stan jest odrzucana")
		void transitionToSameStatusIsRejected(ReservationStatus status) {
			Reservation reservation = futureReservation(status);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, status));

			assertTrue(ex.getMessage().contains("already has status"));
			assertRejectedWithoutSaving(reservation, status);
		}

		static Stream<Arguments> transitionsOutOfFinalStates() {
			return Stream.of(
				Arguments.of(ReservationStatus.CANCELED, ReservationStatus.PENDING),
				Arguments.of(ReservationStatus.CANCELED, ReservationStatus.CONFIRMED),
				Arguments.of(ReservationStatus.CANCELED, ReservationStatus.COMPLETED),
				Arguments.of(ReservationStatus.COMPLETED, ReservationStatus.PENDING),
				Arguments.of(ReservationStatus.COMPLETED, ReservationStatus.CONFIRMED),
				Arguments.of(ReservationStatus.COMPLETED, ReservationStatus.CANCELED)
			);
		}

		@ParameterizedTest(name = "{0} -> {1} jest odrzucane")
		@MethodSource("transitionsOutOfFinalStates")
		@DisplayName("Wyjście ze stanu końcowego jest odrzucane")
		void transitionOutOfFinalStateIsRejected(ReservationStatus from, ReservationStatus to) {

			Reservation reservation = pastReservation(from);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, to));

			assertTrue(ex.getMessage().contains("final state"));
			assertRejectedWithoutSaving(reservation, from);
		}

		@Test
		@DisplayName("PENDING -> COMPLETED jest odrzucane nawet po endTime (pominięcie potwierdzenia)")
		void pendingCannotBeCompleted() {
			Reservation reservation = pastReservation(ReservationStatus.PENDING);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, ReservationStatus.COMPLETED));

			assertTrue(ex.getMessage().contains("Invalid transition"));
			assertRejectedWithoutSaving(reservation, ReservationStatus.PENDING);
		}

		@Test
		@DisplayName("CONFIRMED -> PENDING jest odrzucane (brak powrotu do oczekiwania)")
		void confirmedCannotGoBackToPending() {
			Reservation reservation = futureReservation(ReservationStatus.CONFIRMED);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, ReservationStatus.PENDING));

			assertTrue(ex.getMessage().contains("Invalid transition"));
			assertRejectedWithoutSaving(reservation, ReservationStatus.CONFIRMED);
		}

		@Test
		@DisplayName("CONFIRMED -> CANCELED jest odrzucane po upływie startTime")
		void confirmedCannotBeCanceledAfterStart() {
			Reservation reservation = ongoingReservation(ReservationStatus.CONFIRMED);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, ReservationStatus.CANCELED));

			assertTrue(ex.getMessage().contains("after start time"));
			assertRejectedWithoutSaving(reservation, ReservationStatus.CONFIRMED);
		}

		@Test
		@DisplayName("CONFIRMED -> COMPLETED jest odrzucane przed endTime")
		void confirmedCannotBeCompletedBeforeEnd() {
			Reservation reservation = ongoingReservation(ReservationStatus.CONFIRMED);
			givenStored(reservation);

			IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> reservationService.changeStatus(ID, ReservationStatus.COMPLETED));

			assertTrue(ex.getMessage().contains("before end time"));
			assertRejectedWithoutSaving(reservation, ReservationStatus.CONFIRMED);
		}

		@Test
		@DisplayName("Zmiana na status null jest odrzucana")
		void nullTargetStatusIsRejected() {
			Reservation reservation = futureReservation(ReservationStatus.PENDING);
			givenStored(reservation);

			assertThrows(IllegalArgumentException.class,
				() -> reservationService.changeStatus(ID, null));

			assertRejectedWithoutSaving(reservation, ReservationStatus.PENDING);
		}

		@Test
		@DisplayName("Niedozwolone przejście przez updateReservation nie zmienia ani statusu, ani czasów")
		void forbiddenTransitionViaUpdateLeavesReservationUntouched() {
			Reservation reservation = futureReservation(ReservationStatus.CONFIRMED);
			LocalDateTime originalStart = reservation.getStartTime();
			LocalDateTime originalEnd = reservation.getEndTime();
			givenStored(reservation);

			assertThrows(IllegalStateException.class,
				() -> reservationService.updateReservation(
					ID, now().plusHours(4), now().plusHours(6), reservation.getSpace(), ReservationStatus.PENDING));

			assertEquals(originalStart, reservation.getStartTime());
			assertEquals(originalEnd, reservation.getEndTime());
			assertRejectedWithoutSaving(reservation, ReservationStatus.CONFIRMED);
		}

		@Test
		@DisplayName("Utworzenie rezerwacji z niepoprawnymi czasami jest odrzucane i nic nie jest zapisywane")
		void invalidNewReservationIsNotSaved() {
			assertThrows(IllegalArgumentException.class,
				() -> reservationService.addReservation(
					null, now().plusHours(1), now().plusHours(3), new Space(1L, "Wasabi", 14)));

			verify(reservationRepository, never()).save(any());
		}
	}

	// Nieistniejąca rezerwacja

	@Nested
	@DisplayName("Nieistniejąca rezerwacja")
	class MissingReservation {

		@Test
		@DisplayName("changeStatus dla nieistniejącego id zgłasza wyjątek i nic nie zapisuje")
		void changeStatusOfMissingReservationThrows() {
			when(reservationRepository.findById(ID)).thenReturn(Optional.empty());

			RuntimeException ex = assertThrows(RuntimeException.class,
				() -> reservationService.changeStatus(ID, ReservationStatus.CONFIRMED));

			assertEquals("No reservation found with given id", ex.getMessage());
			verify(reservationRepository, never()).save(any());
		}

		@Test
		@DisplayName("updateReservation dla nieistniejącego id zgłasza wyjątek i nic nie zapisuje")
		void updateOfMissingReservationThrows() {
			when(reservationRepository.findById(ID)).thenReturn(Optional.empty());

			RuntimeException ex = assertThrows(RuntimeException.class,
				() -> reservationService.updateReservation(
					ID, now().plusHours(3), now().plusHours(5), new Space(1L, "Wasabi", 14),
					ReservationStatus.CONFIRMED));

			assertEquals("No reservation found with given id", ex.getMessage());
			verify(reservationRepository, never()).save(any());
		}

		@Test
		@DisplayName("findById dla nieistniejącego id zgłasza wyjątek")
		void findMissingReservationThrows() {
			when(reservationRepository.findById(ID)).thenReturn(Optional.empty());

			RuntimeException ex = assertThrows(RuntimeException.class,
				() -> reservationService.findById(ID));

			assertEquals("No reservation found with given id", ex.getMessage());
		}
	}
}
