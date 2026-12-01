package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CustomerAndSqlTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void customerApiDayDuTinhNangVaLoi() throws Exception {
        // Tạo khách hàng hợp lệ, không truyền memberLevel -> mặc định STANDARD
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"  Trần Thị Thu  \",\"email\":\"thu.test@example.com\",\"phone\":\"0912345678\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value("Trần Thị Thu"))
                .andExpect(jsonPath("$.email").value("thu.test@example.com"))
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        // Email trùng -> 409 CONFLICT
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Người Khác\",\"email\":\"thu.test@example.com\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        // fullName dưới 2 ký tự sau trim + memberLevel lạ -> 400 VALIDATION_FAILED
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"  A  \",\"email\":\"bad-email\",\"phone\":\"123\",\"memberLevel\":\"VIP\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details").isNotEmpty());

        // JSON hỏng -> 400 BAD_REQUEST (không 500)
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // Xem chi tiết & không tìm thấy
        mvc.perform(get("/api/customers/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("an.nguyen@example.com"));

        mvc.perform(get("/api/customers/99999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // Phân trang mặc định và vượt trang
        mvc.perform(get("/api/customers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(8))
                .andExpect(jsonPath("$.content[0].email").value("an.nguyen@example.com"));

        mvc.perform(get("/api/customers?page=99&size=8"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").isNumber());

        // Tham số phân trang sai -> 400 BAD_REQUEST
        mvc.perform(get("/api/customers?page=-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?size=31"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void kiemTraSqlFresherF1F2F3() throws Exception {
        // Kiểm tra F1: tạo bảng employees và các ràng buộc
        jdbcTemplate.execute("DROP TABLE IF EXISTS employees");
        String f1Sql = Files.readString(Path.of("sql/fresher/f1_employees.sql"), StandardCharsets.UTF_8);
        jdbcTemplate.execute(f1Sql);
        try {
            // Chèn hợp lệ (không truyền room_id và hired_at)
            jdbcTemplate.update(
                    "INSERT INTO employees (full_name, email, role, salary) VALUES (?, ?, ?, ?)",
                    "Nguyễn Văn A", "nv.a@cinema.vn", "CASHIER", 5_000_000L);

            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT id, room_id, hired_at FROM employees WHERE email = ?", "nv.a@cinema.vn");
            assertNotNull(row.get("id"));
            assertNull(row.get("room_id"));
            assertNotNull(row.get("hired_at"));

            // Chặn trùng email
            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbcTemplate.update(
                            "INSERT INTO employees (full_name, email, role, salary) VALUES (?, ?, ?, ?)",
                            "Trùng Email", "nv.a@cinema.vn", "MANAGER", 8_000_000L));

            // Chặn role sai
            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbcTemplate.update(
                            "INSERT INTO employees (full_name, email, role, salary) VALUES (?, ?, ?, ?)",
                            "Role Sai", "role.sai@cinema.vn", "ADMIN", 5_000_000L));

            // Chặn salary < 4.000.000
            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbcTemplate.update(
                            "INSERT INTO employees (full_name, email, role, salary) VALUES (?, ?, ?, ?)",
                            "Lương Thấp", "luong.thap@cinema.vn", "TECHNICIAN", 3_999_999L));

            // Chặn room_id không tồn tại
            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbcTemplate.update(
                            "INSERT INTO employees (full_name, email, role, room_id, salary) VALUES (?, ?, ?, ?, ?)",
                            "Phòng Ảo", "phong.ao@cinema.vn", "CASHIER", 9999L, 5_000_000L));
        } finally {
            jdbcTemplate.execute("DROP TABLE IF EXISTS employees");
        }

        // Kiểm tra F2: cột genre, so_phim, so_ve
        String f2Sql = Files.readString(Path.of("sql/fresher/f2_ve_theo_the_loai.sql"), StandardCharsets.UTF_8);
        List<Map<String, Object>> f2Rows = jdbcTemplate.queryForList(f2Sql);
        assertEquals(5, f2Rows.size(), "Phải trả về đủ 5 thể loại trong bảng movies");
        assertTrue(f2Rows.get(0).containsKey("genre"));
        assertTrue(f2Rows.get(0).containsKey("so_phim"));
        assertTrue(f2Rows.get(0).containsKey("so_ve"));

        // Kiểm tra F3: cột full_name, email, tong_ve và tất cả >= 6
        String f3Sql = Files.readString(Path.of("sql/fresher/f3_khach_mua_nhieu.sql"), StandardCharsets.UTF_8);
        List<Map<String, Object>> f3Rows = jdbcTemplate.queryForList(f3Sql);
        assertFalse(f3Rows.isEmpty());
        for (Map<String, Object> r : f3Rows) {
            assertTrue(r.containsKey("full_name"));
            assertTrue(r.containsKey("email"));
            assertTrue(r.containsKey("tong_ve"));
            assertTrue(((Number) r.get("tong_ve")).longValue() >= 6);
        }
    }

    @Test
    void kiemTraSqlInternI1I2I3() throws Exception {
        String i1Sql = Files.readString(Path.of("sql/intern/i1_phim_thang_11.sql"), StandardCharsets.UTF_8);
        List<Map<String, Object>> i1Rows = jdbcTemplate.queryForList(i1Sql);
        assertEquals(3, i1Rows.size(), "Dữ liệu mẫu có 3 phim khởi chiếu tháng 11/2026");
        assertTrue(i1Rows.get(0).containsKey("title"));
        assertTrue(i1Rows.get(0).containsKey("genre"));
        assertTrue(i1Rows.get(0).containsKey("release_date"));

        String i2Sql = Files.readString(Path.of("sql/intern/i2_suat_buoi_toi.sql"), StandardCharsets.UTF_8);
        List<Map<String, Object>> i2Rows = jdbcTemplate.queryForList(i2Sql);
        assertFalse(i2Rows.isEmpty());
        assertTrue(i2Rows.get(0).containsKey("title"));
        assertTrue(i2Rows.get(0).containsKey("room_name"));
        assertTrue(i2Rows.get(0).containsKey("start_time"));
        assertTrue(i2Rows.get(0).containsKey("available_seats"));

        String i3Sql = Files.readString(Path.of("sql/intern/i3_ve_khach_gold.sql"), StandardCharsets.UTF_8);
        List<Map<String, Object>> i3Rows = jdbcTemplate.queryForList(i3Sql);
        assertFalse(i3Rows.isEmpty());
        assertTrue(i3Rows.get(0).containsKey("booking_id"));
        assertTrue(i3Rows.get(0).containsKey("full_name"));
        assertTrue(i3Rows.get(0).containsKey("title"));
        assertTrue(i3Rows.get(0).containsKey("total_amount"));
    }
}
