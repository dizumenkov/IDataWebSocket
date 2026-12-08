package fi.iki.elonen;
import java.util.Map;
public class NanoHTTPD {
  public static final String MIME_PLAINTEXT="text/plain";
  public NanoHTTPD(String hostname,int port){}
  public enum Method { GET, POST }
  public interface IHTTPSession { Map<String,String> getHeaders(); Method getMethod(); String getUri(); }
  public static class Response {
    public enum Status { OK, FORBIDDEN, METHOD_NOT_ALLOWED, NOT_FOUND }
    public void addHeader(String name,String value){}
  }
  public static Response newFixedLengthResponse(Response.Status status,String mime,String text){ return new Response(); }
  public Response serve(IHTTPSession session){ return new Response(); }
  public void start(int timeout,boolean daemon) throws java.io.IOException {}
  public void stop(){}
}
