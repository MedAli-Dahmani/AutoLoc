package tn.esprit.autoloc.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import tn.esprit.autoloc.domain.Client;
import tn.esprit.autoloc.domain.Contrat;
import tn.esprit.autoloc.domain.Reservation;
import tn.esprit.autoloc.domain.StatutReservation;
import tn.esprit.autoloc.domain.StatutVehicule;
import tn.esprit.autoloc.domain.Vehicule;
import tn.esprit.autoloc.exception.ResourceNotFoundException;
import tn.esprit.autoloc.mapper.ReservationMapper;
import tn.esprit.autoloc.repository.IClientRepository;
import tn.esprit.autoloc.repository.IContratRepository;
import tn.esprit.autoloc.repository.IReservationRepository;
import tn.esprit.autoloc.repository.IVehiculeRepository;
import tn.esprit.autoloc.web.dto.ReservationRequestDTO;
import tn.esprit.autoloc.web.dto.ReservationResponseDTO;
import tn.esprit.autoloc.web.dto.ReservationWithContratRequestDTO;

@Service
@RequiredArgsConstructor
public class ReservationServiceImpl implements IReservationService {

    private final IReservationRepository reservationRepository;
    private final IClientRepository clientRepository;
    private final IVehiculeRepository vehiculeRepository;
    private final IContratRepository contratRepository;
    private final ReservationMapper reservationMapper;

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponseDTO create(ReservationRequestDTO dto) {
        verifierDates(dto.getDateDebut(), dto.getDateFin());

        Reservation reservation = reservationMapper.toEntity(dto);
        reservation.setClient(getClient(dto.getIdClient()));
        reservation.setVehicule(getVehicule(dto.getIdVehicule()));

        verifierDisponibilite(reservation);
        return reservationMapper.toDto(reservationRepository.save(reservation));
    }

    @Override
    public ReservationResponseDTO findById(Long id) {
        return reservationMapper.toDto(getReservation(id));
    }

    @Override
    public List<ReservationResponseDTO> findAll() {
        return reservationRepository.findAll()
                .stream()
                .map(reservationMapper::toDto)
                .toList();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponseDTO update(Long id, ReservationRequestDTO dto) {
        verifierDates(dto.getDateDebut(), dto.getDateFin());

        Reservation existant = getReservation(id);
        Vehicule vehicule = getVehicule(dto.getIdVehicule());
        Client client = getClient(dto.getIdClient());

        reservationMapper.updateEntity(existant, dto);
        existant.setClient(client);
        existant.setVehicule(vehicule);

        verifierDisponibilite(existant);
        return reservationMapper.toDto(reservationRepository.save(existant));
    }

    @Override
    public void deleteById(Long id) {
        if (!reservationRepository.existsById(id)) {
            throw new ResourceNotFoundException("Reservation", id);
        }
        reservationRepository.deleteById(id);
    }

    @Override
    @Transactional
    public ReservationResponseDTO affecterReservationAClient(
            Long idReservation, String nom, String prenom) {

        Reservation reservation = getReservation(idReservation);
        Client client = clientRepository.findFirstByNomAndPrenom(nom, prenom)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Aucun client nommé " + prenom + " " + nom));

        reservation.setClient(client);
        return reservationMapper.toDto(reservationRepository.save(reservation));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponseDTO creerReservationEtContratAssocie(
            ReservationWithContratRequestDTO requestDTO) {

        verifierDates(requestDTO.getDateDebut(), requestDTO.getDateFin());

        Client client = getClient(requestDTO.getIdClient());
        Vehicule vehicule = getVehicule(requestDTO.getIdVehicule());

        Reservation reservation = reservationMapper.toEntity(requestDTO);
        reservation.setClient(client);
        reservation.setVehicule(vehicule);
        verifierDisponibilite(reservation);

        Contrat contrat = new Contrat();
        contrat.setDateSignature(requestDTO.getDateSignature());
        contrat.setValide(requestDTO.isValide());
        contrat.setMontantTotal(calculerMontant(
                vehicule, requestDTO.getDateDebut(), requestDTO.getDateFin()));

        reservation.setContrat(contratRepository.save(contrat));
        return reservationMapper.toDto(reservationRepository.save(reservation));
    }

    @Override
    public List<ReservationResponseDTO> findByClientVehiculeEtPeriode(
            Long idClient, Long idVehicule, LocalDate debut, LocalDate fin) {

        verifierDates(debut, fin);
        return reservationRepository
                .findByClientIdClientAndVehiculeIdVehiculeAndDateFinBetweenOrderByDateFinDesc(
                        idClient, idVehicule, debut, fin)
                .stream()
                .map(reservationMapper::toDto)
                .toList();
    }

    private void verifierDisponibilite(Reservation reservation) {
        if (reservation.getStatut() != StatutReservation.CONFIRMEE) {
            return;
        }

        Vehicule vehicule = reservation.getVehicule();
        if (vehicule.getStatut() == StatutVehicule.MAINTENANCE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Ce véhicule est en maintenance");
        }

        long conflits = reservationRepository.compterChevauchements(
                vehicule.getIdVehicule(),
                StatutReservation.CONFIRMEE,
                reservation.getDateDebut(),
                reservation.getDateFin(),
                reservation.getIdReservation());

        if (conflits > 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ce véhicule est déjà réservé sur cette période");
        }
    }

    private BigDecimal calculerMontant(
            Vehicule vehicule, LocalDate dateDebut, LocalDate dateFin) {

        long nbJours = Math.max(1, ChronoUnit.DAYS.between(dateDebut, dateFin));
        return vehicule.getTarifJournalier().multiply(BigDecimal.valueOf(nbJours));
    }

    private void verifierDates(LocalDate dateDebut, LocalDate dateFin) {
        if (dateFin.isBefore(dateDebut)) {
            throw new IllegalArgumentException(
                    "La date de fin ne peut pas précéder la date de début");
        }
    }

    private Reservation getReservation(Long id) {
        return reservationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation", id));
    }

    private Client getClient(Long idClient) {
        return clientRepository.findById(idClient)
                .orElseThrow(() -> new ResourceNotFoundException("Client", idClient));
    }

    private Vehicule getVehicule(Long idVehicule) {
        return vehiculeRepository.trouverPourReservation(idVehicule)
                .orElseThrow(() -> new ResourceNotFoundException("Vehicule", idVehicule));
    }
}