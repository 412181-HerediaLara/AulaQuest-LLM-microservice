import java.net.Socket;

public class HealthCheck {
  public static void main(String[] args) {
    try (Socket s = new Socket("127.0.0.1", 1080)) {
      System.out.println("OK");
      System.exit(0);
    } catch (Exception e) {
      System.err.println("FAIL: " + e.getMessage());
      System.exit(1);
    }
  }
}
