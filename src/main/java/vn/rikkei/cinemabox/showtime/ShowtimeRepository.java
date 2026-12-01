package vn.rikkei.cinemabox.showtime;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {
    Long countByRoomId(Long movieId);
}
