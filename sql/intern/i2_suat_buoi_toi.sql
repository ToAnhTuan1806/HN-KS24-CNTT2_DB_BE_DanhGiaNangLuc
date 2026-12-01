-- I2. Suất chiếu buổi tối còn ghế (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT m.title, r.name AS room_name, s.start_time, s.available_seats
FROM showtimes s
JOIN movies m ON s.movie_id = m.id
JOIN rooms r ON s.room_id = r.id
WHERE HOUR (s.start_time) >= 18 AND s.available_seats > 0
ORDER BY s.start_time ASC, r.name ASC;