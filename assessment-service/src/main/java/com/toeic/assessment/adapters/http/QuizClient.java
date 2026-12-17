package com.toeic.assessment.adapters.http;
import com.toeic.assessment.core.ExamSnapshot;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
@Component public class QuizClient {
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
 private final ObjectMapper json;private final String content,membership,key;
 QuizClient(ObjectMapper json,@Value("${services.content-url}") String content,@Value("${services.membership-url}") String membership,@Value("${services.internal-key}") String key){this.json=json;this.content=content;this.membership=membership;this.key=key;}
 public record QuizQuestion(UUID id,String prompt,Map<String,String> options,String correctChoice,String explanation,String passageText,String audioUrl,String imageUrl,UUID groupId){
  public QuizQuestion(UUID id,String prompt,Map<String,String> options,String correctChoice,String explanation){
   this(id, prompt, options, correctChoice, explanation, null, null, null, null);
  }
 }
 public record Snapshot(UUID quizId,boolean premium,List<QuizQuestion> questions){}
 public record Entitlement(String plan,int dailyLimit){}
 private JsonNode request(String url) {
  try {var req=HttpRequest.newBuilder(URI.create(url)).header("X-Service-Key",key).timeout(Duration.ofSeconds(20)).GET().build();var r=http.send(req,HttpResponse.BodyHandlers.ofString());
   if(r.statusCode()==404)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Quiz not found");
   if(r.statusCode()!=200){System.err.println("Dependency HTTP "+r.statusCode()+" path="+URI.create(url).getPath());throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Dependency not available");}return json.readTree(r.body());
  }catch(ResponseStatusException e){throw e;}catch(InterruptedException e){Thread.currentThread().interrupt();throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);}catch(Exception e){System.err.println("Dependency exception: "+e.getClass().getName()+" - "+e.getMessage());throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Dependency not available",e);}
 }
 public Snapshot snapshot(UUID quizId){JsonNode body=request(content+"/ms/v1/contents/quizzes/internal/"+quizId+"/snapshot");var qs=new ArrayList<QuizQuestion>();
  for(JsonNode q:body.path("questions")){
   Map<String,String> opts=new LinkedHashMap<>();
   for(String option:List.of("A","B","C","D")) {
    if (q.path("choices").hasNonNull(option)) {
     opts.put(option, q.path("choices").path(option).asText());
    }
   }
   String passage = q.hasNonNull("passageText") ? q.path("passageText").asText() : null;
   String audio = q.hasNonNull("audioUrl") ? q.path("audioUrl").asText() : null;
   String image = q.hasNonNull("imageUrl") ? q.path("imageUrl").asText() : null;
   UUID group = (q.hasNonNull("groupId") && !q.path("groupId").asText().isBlank()) ? UUID.fromString(q.path("groupId").asText()) : null;
   qs.add(new QuizQuestion(UUID.fromString(q.path("id").asText()),q.path("prompt").asText(),opts,q.path("correctChoice").asText(),q.path("explanation").asText(),passage,audio,image,group));
  }
  if(qs.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"Empty quiz");return new Snapshot(quizId,body.path("quiz").path("premium").asBoolean(),qs);
 }
 public ExamSnapshot examSnapshot(UUID testId) {
  var body = request(content + "/ms/v1/contents/quizzes/internal/exam-sets/" + testId + "/snapshot");
  try {
   return json.treeToValue(body, ExamSnapshot.class);
  } catch (RuntimeException failure) {
   throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid exam snapshot", failure);
  }
 }

 public MediaResponse openExamMedia(UUID mediaId, String method, String range, String ifRange) throws IOException {
  return openMedia("exam-media", mediaId.toString(), method, range, ifRange);
 }

 public MediaResponse openMedia(String fileName, String method, String range, String ifRange) throws IOException {
  return openMedia("media", fileName, method, range, ifRange);
 }

 private MediaResponse openMedia(String type, String fileName, String method, String range, String ifRange) throws IOException {
  URI uri = org.springframework.web.util.UriComponentsBuilder.fromUriString(content)
          .pathSegment("ms", "v1", "contents", "quizzes", "internal", type, fileName)
          .build().encode().toUri();
  var connection = (HttpURLConnection) uri.toURL().openConnection();
  try {
   connection.setInstanceFollowRedirects(false);
   connection.setConnectTimeout(2_000);
   connection.setReadTimeout(3_000);
   connection.setRequestMethod(method);
   connection.setRequestProperty("X-Service-Key", key);
   if (range != null) connection.setRequestProperty("Range", range);
   if (ifRange != null) connection.setRequestProperty("If-Range", ifRange);
   return new MediaResponse(connection, connection.getResponseCode());
  } catch (IOException | RuntimeException failure) {
   connection.disconnect();
   throw failure;
  }
 }

 public record MediaResponse(HttpURLConnection connection, int status) implements AutoCloseable {
  @Override
  public void close() {
   connection.disconnect();
  }
 }

 public Entitlement entitlement(UUID user){JsonNode body=request(membership+"/api/v1/memberships/internal/"+user);return new Entitlement(body.path("planCode").asText("FREE"),body.path("maxPracticePerDay").asInt(10));}
}
