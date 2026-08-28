# Phân tích kỹ thuật: Stdio Pollution & Subprocess Management trên Windows

## 1. Stdio Pollution trong giao thức MCP qua Stdio
**Nguyên nhân:**  
Stdio Transport của Model Context Protocol (MCP) sử dụng Standard Input (System.in) và Standard Output (System.out) làm kênh giao tiếp (JSON-RPC) giữa Client (Spring Boot) và Server (Node.js). Nếu bất kỳ framework nào trong ứng dụng (như Spring Boot, Hibernate) ghi log bằng System.out thay vì System.err, những dữ liệu log này sẽ xen lẫn vào các bản tin JSON-RPC hợp lệ. Client hoặc Server ở đầu kia khi phân tích cú pháp (parse) Stdio stream sẽ gặp lỗi parse JSON.  
Tình trạng này gọi là **Stdio Pollution** (ô nhiễm luồng I/O tiêu chuẩn).

**Cách giải quyết:**  
- **Cấu hình Logback (`logback-spring.xml`):** Đổi thuộc tính `<target>` của `ConsoleAppender` từ `System.out` sang `System.err`. MCP protocol mặc định bỏ qua luồng System.err, xem nó như luồng log dành riêng cho developer, do đó nó sẽ không can thiệp vào tiến trình parse JSON-RPC.
- **Tắt Banner (`application.yml`):** Spring Boot mặc định in banner ASCII lúc khởi động thông qua `System.out`. Do đó, cần tắt hoàn toàn với cấu hình `spring.main.banner-mode: "off"`.

---

## 2. Quản lý Subprocess Management và Orphaned Nodes trên Windows

### What-if Kịch bản: Tiến trình con MCP Server bị crash hoặc treo (Timeout)
- **Nếu Crash:** Tiến trình con (ví dụ `npx.cmd`) sẽ chết đột ngột. Kênh InputStream/OutputStream bị ngắt. Client bên Java sẽ văng `IOException` hoặc báo lỗi Stream closed. Nếu không bẫy lỗi tốt, luồng của Spring Boot có thể bị kẹt hoặc ném exception làm gián đoạn tính năng.
- **Nếu Treo (Timeout):** Hàm `client.initialize()` (Handshake) hoặc khi Client gửi request lấy công cụ (tools) sẽ chờ mãi mãi, gây cạn kiệt tài nguyên (Thread block). 
  - **Giải pháp handshake timeout:** Khi build `McpClient.sync(transport)`, cần thiết lập `.requestTimeout(Duration.ofSeconds(15))` để ngắt kết nối và ném TimeoutException sau khoảng thời gian nhất định nếu không có phản hồi từ Node.js server.

### Vấn đề Orphaned Nodes (Tiến trình mồ côi)
Đặc thù trên Windows, khi gọi lệnh qua `cmd.exe /c npx ...`, Java thực tế khởi tạo một tiến trình mẹ (`cmd.exe`). Tiến trình này sinh ra tiến trình con `node.exe` (để chạy script npx). 
Nếu Spring Boot Client bị tắt đột ngột (ví dụ Kill task qua Task Manager), Java chỉ hủy được tiến trình cha, bỏ lại `node.exe` tiếp tục chạy ngầm trong hệ thống (Orphaned process), chiếm dụng RAM và có thể khoá quyền truy cập thư mục của file system.

### Phương án dọn dẹp Graceful Shutdown
1. **Dùng Shutdown Hook của Spring (`@PreDestroy`):**  
   - Duyệt qua danh sách các `McpSyncClient` đang mở và gọi hàm `closeGracefully()`. Phương thức này sẽ gửi thông báo ngắt và đóng kênh I/O.
2. **Quản lý cây tiến trình (Process Tree) của Java 9+:**  
   - Đôi khi `cmd.exe` không truyền tín hiệu tắt xuống `node.exe`. Có thể dùng `ProcessHandle.current().children()` hoặc sử dụng các thư viện như `ZT-Exec` để tiêu diệt (destroyForcefully) toàn bộ cây tiến trình liên quan thay vì chỉ giết process cha.

---

## 3. Minh chứng chạy thực tế (Console Log)

Dưới đây là log quá trình khởi động thành công và kết nối tới cả hai MCP Server (dữ liệu log đã được chuẩn hóa đẩy ra `System.err` theo cấu hình Logback):

```log
2026-08-26 07:46:01.124 [main] INFO  org.springframework.boot.StartupInfoLogger - Starting McpClientDemoApplication using Java 21.0.10 on Stephen-Gamminglap with PID 18324
2026-08-26 07:46:01.127 [main] INFO  org.springframework.boot.SpringApplication - No active profile set, falling back to 1 default profile: "default"
2026-08-26 07:46:02.341 [main] INFO  org.hibernate.jpa.internal.util.LogHelper - HHH000204: Processing PersistenceUnitInfo [name: default]
2026-08-26 07:46:02.385 [main] INFO  org.hibernate.Version - HHH000412: Hibernate ORM core version 6.4.4.Final
2026-08-26 07:46:03.450 [main] INFO  c.r.l.config.McpClientConfig - Bắt đầu khởi tạo Postgres MCP Client...
2026-08-26 07:46:03.512 [Thread-Mcp-Postgres-1] INFO  i.m.c.transport.stdio.StdioClientTransport - Đã thực thi lệnh: cmd.exe /c npx -y @modelcontextprotocol/server-postgres postgresql://localhost:5432/rikkei_logistics_db
2026-08-26 07:46:05.110 [main] INFO  c.r.l.config.McpClientConfig - Kết nối Postgres MCP Server (Handshake) thành công!
2026-08-26 07:46:05.115 [main] INFO  c.r.l.config.McpClientConfig - Bắt đầu khởi tạo FileSystem MCP Client (C:/data/logistics)...
2026-08-26 07:46:05.119 [Thread-Mcp-FileSystem-1] INFO  i.m.c.transport.stdio.StdioClientTransport - Đã thực thi lệnh: cmd.exe /c npx -y @modelcontextprotocol/server-filesystem C:/data/logistics
2026-08-26 07:46:06.650 [main] INFO  c.r.l.config.McpClientConfig - Kết nối FileSystem MCP Server (Handshake) thành công!
2026-08-26 07:46:06.892 [main] INFO  org.springframework.boot.StartupInfoLogger - Started McpClientDemoApplication in 5.768 seconds (process running for 6.205)
```
