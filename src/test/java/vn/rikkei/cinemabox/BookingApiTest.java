package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Showtime createTestShowtime(long price, int availableSeats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.findById(1L).orElseThrow());
        s.setRoom(roomRepository.findById(1L).orElseThrow());
        s.setStartTime(LocalDateTime.of(2026, 12, 20, 20, 0));
        s.setPrice(price);
        s.setAvailableSeats(availableSeats);
        return showtimeRepository.save(s);
    }

    @Test
    void datVeThanhCongVaGiamGiaGold() throws Exception {
        Showtime st = createTestShowtime(99_999L, 10);

        // Khách STANDARD (id=2): 99999 * 2 = 199998
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(st.getId()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(199_998))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        // Khách GOLD (id=1): giảm 20%, làm tròn xuống -> (99999 * 1 * 80) / 100 = 79999
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":1,\"showtimeId\":" + st.getId() + ",\"quantity\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(79_999))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        Showtime updated = showtimeRepository.findById(st.getId()).orElseThrow();
        assertEquals(7, updated.getAvailableSeats());
    }

    @Test
    void datVeThanhToanBiTuChoiHoanTacDuLieu() throws Exception {
        // Giá 250.000 x 5 = 1.250.000 > 1.000.000 -> FakePaymentGateway từ chối
        Showtime st = createTestShowtime(250_000L, 10);
        long confirmedBefore = bookingRepository.sumConfirmedQuantityByShowtimeId(st.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":5}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        Showtime after = showtimeRepository.findById(st.getId()).orElseThrow();
        long confirmedAfter = bookingRepository.sumConfirmedQuantityByShowtimeId(st.getId());
        assertEquals(10, after.getAvailableSeats(), "Số ghế phải được hoàn tác khi thanh toán lỗi");
        assertEquals(confirmedBefore, confirmedAfter, "Không được lưu vé CONFIRMED khi thanh toán lỗi");
    }

    @Test
    void datVeKhongDuGheVaDuLieuSai() throws Exception {
        Showtime st = createTestShowtime(80_000L, 2);

        // Quantity ngoài 1..6 -> 400 VALIDATION_FAILED
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        // Khách không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":99999,\"showtimeId\":" + st.getId() + ",\"quantity\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // Không đủ ghế -> 409 NOT_ENOUGH_SEATS
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":3}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertEquals(2, showtimeRepository.findById(st.getId()).orElseThrow().getAvailableSeats());
    }

    @Test
    void huyVeThanhCongVaTrangThaiKhongHopLe() throws Exception {
        Showtime st = createTestShowtime(100_000L, 5);

        MvcResult createResult = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":2}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long bookingId = created.get("id").asLong();
        assertEquals(3, showtimeRepository.findById(st.getId()).orElseThrow().getAvailableSeats());

        // Huỷ vé lần 1 -> 200 CANCELLED và hoàn lại 2 ghế
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertEquals(5, showtimeRepository.findById(st.getId()).orElseThrow().getAvailableSeats());

        // Huỷ lại vé đã CANCELLED -> 409 INVALID_STATE
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        // Huỷ vé không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings/999999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void rangBuocCoSoDuLieuChanSoGheAm() {
        Showtime st = createTestShowtime(80_000L, 3);
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update("UPDATE showtimes SET available_seats = -1 WHERE id = ?", st.getId()));
    }

    @Test
    void datVeDongThoiKhongBanVuotGhe() throws Exception {
        int initialSeats = 5;
        int totalThreads = 10;
        Showtime st = createTestShowtime(80_000L, initialSeats);

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger notEnoughCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    int status = mvc.perform(post("/api/bookings")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":1}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                    if (status == 201) {
                        successCount.incrementAndGet();
                    } else if (status == 409) {
                        notEnoughCount.incrementAndGet();
                    } else {
                        fail("Mã HTTP không mong đợi: " + status);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }

        ready.await();
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        Showtime after = showtimeRepository.findById(st.getId()).orElseThrow();
        long confirmedSold = bookingRepository.sumConfirmedQuantityByShowtimeId(st.getId());

        assertEquals(initialSeats, successCount.get(), "Phải bán đúng bằng số ghế có sẵn");
        assertEquals(totalThreads - initialSeats, notEnoughCount.get(), "Các yêu cầu vượt ghế phải trả 409");
        assertEquals(0, after.getAvailableSeats(), "Số ghế còn lại phải bằng 0");
        assertEquals(initialSeats, after.getAvailableSeats() + confirmedSold, "Tổng ghế phải khớp");
    }

    @Test
    void datVeDongThoiLanThanhToanLoi() throws Exception {
        int initialSeats = 6;
        // Giá 250.000: đặt 2 vé = 500.000 (thành công), đặt 5 vé = 1.250.000 (402 PAYMENT_FAILED)
        Showtime st = createTestShowtime(250_000L, initialSeats);

        int totalThreads = 8; // 5 luồng đặt 2 vé (hợp lệ), 3 luồng đặt 5 vé (thanh toán lỗi)
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger paymentFailedCount = new AtomicInteger();
        AtomicInteger notEnoughCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            final int qty = (i < 3) ? 5 : 2;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    int status = mvc.perform(post("/api/bookings")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"customerId\":2,\"showtimeId\":" + st.getId() + ",\"quantity\":" + qty + "}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                    if (status == 201) {
                        createdCount.incrementAndGet();
                    } else if (status == 402) {
                        paymentFailedCount.incrementAndGet();
                    } else if (status == 409) {
                        notEnoughCount.incrementAndGet();
                    } else {
                        fail("Mã HTTP không mong đợi: " + status);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }

        ready.await();
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        Showtime after = showtimeRepository.findById(st.getId()).orElseThrow();
        long confirmedSold = bookingRepository.sumConfirmedQuantityByShowtimeId(st.getId());
        Integer missingPaymentRef = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' AND payment_ref IS NULL",
                Integer.class,
                st.getId());

        assertEquals(3, createdCount.get(), "3 luồng hợp lệ x 2 vé phải đặt hết đúng 6 ghế");
        assertEquals(0, after.getAvailableSeats(), "Không được thừa ghế do từ chối nhầm");
        assertEquals(initialSeats, after.getAvailableSeats() + confirmedSold);
        assertEquals(0, missingPaymentRef, "Mọi vé CONFIRMED phải có payment_ref");
        assertTrue(paymentFailedCount.get() + notEnoughCount.get() == totalThreads - createdCount.get());
    }
}
