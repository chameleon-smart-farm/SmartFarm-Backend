# **SmartFarm-Backend**

카멜레온 SMART FARM 백엔드 Repo

# 시작 방법

1. MariaDB + Redis 실행
2. Mosquitto Broker 실행
3. greengrass 실행
4. 프로젝트 실행

<br>

# **폴더 구조**

- domain : 각 기능별 API 정의
- global : 설정, filter 등 다양한 domain에서 사용되는 기능 정의
- resources : mapper와 logback, application.properties 저장


## domain

- fcm : Firebase Cloud Messaging 관련 API
- geocoding : 스마트팜 주소를 위도, 경도로 변환
    
    → 추후 관리자 페이지에서 이용
    
- house : OPC UA에 저장되어 있는 농장 정보 조회
- house_machine : 농장의 각종 기기 데이터 상태 조회와 동작 관리
- house_status : OPC UA에 저장되어 있는 농장의 각종 상태 데이터 반환
- login : 로그인, 로그아웃, 사용자 이름 조회 등 token을 사용한 기능
- mqtt : MQTT 메시지 발행, 구독, 연결 상태 및 수신 기능
- reservation : 농장 기기 예약 CRUD
- user : 사용자 정보 CRU와 회원가입 기능

## global

- config : 설정 파일
    - cache, Redis, Security, Swagger, Cors(WebConfig), Bucket(Rate Limit), FCM, MQTT, Executor 설정
- exception : 예외 처리
- filter : token 검사, Rate Limit 검사, 로깅, RSA 필터
- jwt : token 발급과 검증, 서비스 파일
- redis : redis 데이터 CRD 파일
- rsa : Request Payload 암호화 파일
- toHouse : 농장 서버 연결 파일 (현재 사용 X)

## resources

- mapper : DB와 통신하기 위한 mybatis의 쿼리문
- application.properties : 공용 설정
    
    → `spring.profiles.active` 의 값을 변경해 어떤 환경의 설정을 사용할지 설정할 수 있다.
    
- application-dev.properties : 개발 환경 설정
- application-prod.properties : 배포 환경 설정
- chameleon-android… : fcm api key
- ChameleonKey.p12 : 로컬 인증서 (테스트용)
- logback.xml : Logstash 연결과 로그 처리

<br><br>

# 핵심 로직 정리

## 회사 서버와 농장 서버

![alt text](image/image.png)

## 로그인, 로그아웃

[Spring Security + JWT + Redis를 이용한 로그인, 로그아웃 구현](https://app.notion.com/p/Spring-Security-JWT-Redis-1b5ba818a2ee808db97fd8a6354bafa3?source=copy_link) 

## 회원가입

![alt text](image/image-1.png)

![alt text](image/image-2.png)

![alt text](image/image-3.png)

## FCM 알림

![alt text](image/image-4.png)

![alt text](image/image-5.png)

## MQTT 통신

- Restful API
    
    ![alt text](image/image-6.png)
    
- Push 알림
    
    ![alt text](image/image-7.png)
    

>💡**CompletableFuture** <br><br>
비동기로 실행 중인 **작업의 결과를 수동으로 설정**하고, 해당 Future를 완료 상태로 만들어 대기 중인 스레드에게 결과를 전달할 때 사용한다. <br>
→ 주로 외부 라이브러리가 비동기 콜백을 지원하거나, **특정 비즈니스 로직 후에 결과를 수동으로 주입해야 할 때 사용**한다. <br>
→ 처음 CompletableFuture를 로직 없이 생성하면 미완료 상태로 생성된다는 것을 이용해 외부에서 complete를 해 완료시키고 완료 후에 데이터를 받아오는 방법이 주로 사용된다. <br>
→ 여기서는 사용자의 Restful API 요청을 처리하는 Service에서 CompletableFuture을 생성하고 OPC UA의 응답을 받는 MQTTConfig에서 CompletableFuture을 complete 처리함과 동시에 OPC UA에서 보내온 데이터를 전달한다. <br>
![alt text](image/image-8.png)
</aside>


### 핵심 로직

1. 사전 설정
    1. AWS IoT Core와 연결하기 위한 인증서 경로와 엔드포인트를 설정한다.
        
        ```java
        @Value("${mqtt.aws.iot.client-id}")
        private String clientId;
        
        @Value("${mqtt.aws.iot.cert-path}")
        private String certPath;  // 사물 인증서 경로
        
        @Value("${mqtt.aws.iot.private-key-path}")
        private String keyPath;   // 사물 개인 키 경로
        
        @Value("${mqtt.aws.iot.endpoint}")
        private String endpoint;  // iot core 엔드 포인트
        
        @Value("${mqtt.aws.iot.port}")
        private Integer port;
        
        @Value("${mqtt.aws.iot.rootCa-path}")
        private String rootCaPath;  // rootCa 경로
        ```
        
    2. 구독 설정 및 요청을 저장할 request_list 설정
        - request_count는 request_id로 사용된다.
        - request_list는 request_count를 key로 CompletableFuture를 저장한다.
        
        ```java
        // 구독 topic +/+로 모든 device로부터 MQTT 메시지를 받게 함.
        private final String topic = "core/topic/tocloud/+/+";
        
        // 누적된 request 수, Map의 key로 동작한다.
        private int request_count = 0;
        
        // CompletableFuture 객체가 저장될 request_list
        private Map<Integer, CompletableFuture> request_list = new HashMap<Integer, CompletableFuture>();
        ```
        
2. 콜백 설정 : AWS IoT Core와 연결이 끊어졌을 때 재연결 설정
    
    ```java
    // 연결이 끊어졌을 때, 재연결 될 때의 콜백
    MqttClientConnectionEvents callbacks = new MqttClientConnectionEvents() {
        @Override
        public void onConnectionInterrupted(int errorCode) {
            if (errorCode != 0) {
                log.debug("MQTT Connection interrupted: " + errorCode + ": " + CRT.awsErrorString(errorCode));
            }
        }
    
        @Override
        public void onConnectionResumed(boolean sessionPresent) {
            log.debug("MQTT Connection resumed: " + (sessionPresent ? "existing session" : "clean session"));
        }
    };
    ```
    
3. 연결 사전 설정
    
    ```java
    // 네트워크 연결
    EventLoopGroup eventLoopGroup = new EventLoopGroup(1);
    HostResolver resolver = new HostResolver(eventLoopGroup);
    ClientBootstrap clientBootstrap = new ClientBootstrap(eventLoopGroup, resolver);
    
    // 인증서, 키를 바탕으로 connection builder 생성
    AwsIotMqttConnectionBuilder builder =
            AwsIotMqttConnectionBuilder.newMtlsBuilderFromPath(certPath, keyPath);
    
    // http 통신 시 rootCa도 필요
    if (rootCaPath != null) {
       builder.withCertificateAuthorityFromPath(null, rootCaPath);
    }
    
    // builder 옵션 설정
    builder.withBootstrap(clientBootstrap)
            .withConnectionEventCallbacks(callbacks)
            .withClientId(clientId)
            .withEndpoint(endpoint)
            .withPort(port.shortValue())
            .withCleanSession(true)
            .withProtocolOperationTimeoutMs(60000);
    ```
    
4. 연결
    
    ```java
    MqttClientConnection connection = builder.build();
    connection.connect().join();
    log.debug("MQTT6 - Connected to AWS IoT Core!");
    ```
    
5. 구독 설정
    - 구독 이벤트 설정 : 구독 메시지를 받으면 JsonObject로 변환해 데이터를 꺼내온다.
        
        ```java
        // 구독
        connection.subscribe(topic, QualityOfService.AT_LEAST_ONCE, (msg) -> {
        
            // 메시지 UTF-8로 decode
            String payload = new String(msg.getPayload(), StandardCharsets.UTF_8);
            log.debug("MQTT - Received: topic : {} , payload : {}", msg.getTopic(), payload);
        
            // 메시지 JsonObject로 변환
            JSONParser jsonParser = new JSONParser();
            try {
                
                Object obj_payload = jsonParser.parse(payload);
                JSONObject result = (JSONObject) obj_payload;
        ```
        
    - PUSH 알림 : request_id가 없거나 0이라면 OPC UA에서 먼저 보내는 메시지이므로 앱으로 PUSH 알림을 보낸다.
        
        ```java
        if(Objects.isNull(result.get("request_id")) || Integer.parseInt(result.get("request_id").toString()) == 0  ){
        
            // request_id가 없거나 0이라면 OPC UA에서 먼저 보내는 메시지이므로 앱으로 PUSH 알림
            
            int house_id = Integer.parseInt(result.get("house_id").toString());
            String user_id = houseMapper.read_user_id(house_id);
        
            FCMMessageDTO fcmMessageDTO = new FCMMessageDTO();
            fcmMessageDTO.setBody(result.get("value").toString());
            // fcmMessageDTO.setUser_id("test");
            fcmMessageDTO.setUser_id(user_id);
            fcmMessageDTO.setTitle("OPC UA에서 보내셨습니다 ^^");
        
            log.debug("MQTT - 메시지 발행하겠습니다.");
        
            fcmService.send_message(fcmMessageDTO);
        
        }
        ```
        
    - Restful API의 응답 : request_id가 있다면 RESTful API의 응답이므로 해당 RESTful API를 찾아서 응답을 반환한다.
        
        ```java
        }else{
        
            // log.debug("MQTT - request_list 확인 : {}", request_list.values());
            
            // request_id가 있다면 RESTful API의 응답이므로 해당 RESTful API를 찾아서 응답 반환
            CompletableFuture future = request_list.get(Integer.parseInt(result.get("request_id").toString()));
        
            if(Objects.nonNull(future)){
        
                future.complete(result.get("value").toString());
                log.debug("MQTT - Received: CompletableFuture {}번에게 {}를 전달했습니다.", result.get("request_id").toString(), result.get("value").toString());
            
            }else{
                log.debug("MQTT - Received: CompletableFuture가 null입니다.");
            }
        
            // 요청을 완료했으므로 제거
            request_list.remove(result.get("request_id"));
        
        }
        ```
        
6. 요청 저장 : Service 에서 호출되며 request_list에 증가된 request_id와 completableFuture를 저장한 후 request_id를 반환한다.
    
    ```java
    // Map에 request_id와 completableFuture를 지정
    public int add_future(CompletableFuture<String> completableFuture){
    
        // request_count를 1 증가시킨 후 Map에 저장
        int request_id = request_count.incrementAndGet();
        request_list.put(request_id, completableFuture);
    
        log.debug("MQTT - request_id {}에 completablaFuture 를 저장완료!", request_id);
    
        return request_id;
    }
    ```
    

### 사용 예시

사용자의 Restful API 요청을 받았으나 이 요청이 OPC UA의 데이터를 필요로 한다면 바로 사용자에게 응답을 보낼 수 없다. OPC UA에게 요청을 보내고 응답을 받은 후에 이 데이터와 함께 사용자에게 Restful API의 응답을 보내야 한다.

→ 이를 위해 CompletableFuture 객체를 생성한 후 thenApplyAsync를 이용해 CompletableFuture 객체가 complete될 때, 즉 OPC UA 로부터 응답을 받을 때 실행할 로직을 정의한다.

→ thenApplyAsync를 이용하면 **스레드는 complete될 때까지 대기하지 않고 다른 작업을 실행하다가 complete될 때 다시 실행**되어 Response를 처리해 프론트로 전송할 수 있다.

- MqttPublisher의 mqttService : CompletableFuture객체를 생성하고 mqtt 메시지를 발행하는 메서드
    - createMqttPublisherDTO 메서드를 통해 mqttPublisherDTO를 생성 후 sendMessage 메서드를 호출해 mqtt 메시지를 발행한다.
    - 파라미터에 따라 오버로드로 4가지 mqttService가 구현되어 있다.
    
    ```java
    /**
     * CompletableFuture객체를 생성하고 mqttConfig에 등록, request_id를 반환
     * house_id를 통해 device_id를 반환
     * createMqttPublisherDTO 메서드를 통해 mqttPublisherDTO를 생성 후 mqtt 메시지를 발행
     * CompletableFuture를 통해 mqtt 응답을 받았을 때 실행할 로직을 정의
     * 
     * @param house_id
     * @param path
     * @param msg
     * @return
     */
    public CompletableFuture<String> mqttService(int house_id, String path, String msg){
    
        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = new CompletableFuture<String>();
        int request_id = mqttConfig.add_future(future);
    
        // house_id로 device_id 가져오기
        String device_id = houseMapper.read_device_id(house_id);
    
        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = createMqttPublisherDTO(device_id + "/" + path, msg, request_id);
        sendMessage(mqttPublisherDTO);
    
        return future.orTimeout(
            10,
            TimeUnit.SECONDS);
    }
    ```
    

- Executor : ExecutorService를 통해 생성된 스레드 풀은 OS 커널에서 새로 부여받은 스레드로 공용 풀과는 별개로 동작한다.
    - 공용 풀은 애플리케이션 전역에서 공유되기 때문에, 특정 기능의 느린 I/O가 공용 풀을 잠식하면 **전혀 다른 기능까지 같이 느려지는** 문제가 생길 수 있다.
    - I/O 작업(외부 API, DB, 파일)은 보통 **전용 ExecutorService**를 두고, 풀 크기/큐 정책을 서비스 특성에 맞게 운영하는 편이 안전하다고 한다.
    - 여기서는 MQTT 구독을 처리하는 AWS EventLoop Thread에서 후속 작업을 처리하지 않도록 하기 위해 사용한다.
    
    ```java
    @Configuration 
    public class ExecutorConfig {
        
        @Bean(name = "executor")
        public TaskExecutor getExecutor() {
    
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(5);
            executor.setMaxPoolSize(10);
            executor.setQueueCapacity(25);
            executor.initialize();
    
            return executor;
    
        }
    
    }
    
    // 사용
    // ExecutorService - 공용 스레드 대신 사용할 스레드
    @Autowired
    @Qualifier("executor")
    private TaskExecutor executor;
    ```
    

- 대기 중 Complete시 사용자에게 보낼 응답 처리
    - mqttPublisher의 mqttService 호출
    - whenComplete를 통해 오류 로그 출력
    - Controller에서 exceptionally 를 통해 예외를 처리
    
    ```java
    public CompletableFuture<StatusDTO> read_double_house_status(String sensor_kind, int house_id) {
            
        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, sensor_kind);
    
        log.debug("HouseStatusService - read_double_house_status : MQTT 메시지 발행 후 결과 대기 중");
    
        return future.thenApplyAsync(response -> {
                            
                            log.debug("HouseStatusService - read_double_house_status : 성공적으로 {}를 전달받았습니다.", response);
    
                            StatusDTO statusDTO = new StatusDTO();
                            statusDTO.setDou_value(Double.parseDouble(response));
    
                            return statusDTO;
    
                        }, executor)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseStatusService - read_double_house_status : " + ex.getClass() + "예외 발생");
                            }
                        });
    }
    ```
    

- 반환 값을 CompletableFuture로 설정해 blocking이 생기지 않도록 처리
    
    ```java
    @GetMapping("/info")
    @Operation(summary = "농장 정보 조회" , description = "사용자가 보유한 모든 농장의 농장 아이디, 농장 이름, 키우는 작물, 주소가 저장된 List를 반환하는 API")
    public CompletableFuture<ResponseEntity<List<HouseInfoDTO>>> read_house(@AuthenticationPrincipal(expression = "PK") int USER_PK) {
        log.info("HouseController : 농장 정보 조회 API ");
        return houseService.read_house(USER_PK).thenApply(result -> new ResponseEntity<>(result, (HttpStatus.OK)))
                                                                    .exceptionally(ex -> {
                                                                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                                                                    
                                                                            if (cause instanceof TimeoutException) {
                                                                                return new ResponseEntity<>((HttpStatus.REQUEST_TIMEOUT));
                                                                            }
                                                                
                                                                        return new ResponseEntity<>((HttpStatus.INTERNAL_SERVER_ERROR));
                                                                    });
    }
    ```
    

## 농장 기기 & 사용자 세팅 제어

- 모든 기기의 상태, 조작 값은 int 타입이며 사용자 설정은 double 타입이다.
    
    → 기기의 상태는 1 과 0으로 이루어져 있으며 1 이 ON, 0 이 OFF이다.
    
- MachineStatusDTO는 int 타입을, MachineSetDTO는 double 타입을 담는 DTO이다.
    
    ```java
    // 기기 상태 - 1,0
    public class MachineStatusDTO {
        private int value; 
    }
    
    // 사용자 설정 - double 값
    public class MachineSetDTO {
        private double value;
    }
    ```
    
- mqttPublisherDTO의 msg에는 status와 operate가 담기며 value에는 기기라면 int값이, 사용자 설정이라면 double 값이 담긴다.

## 농장 상태 조회

- 각 센서의 데이터는 double 타입이며 시스템 모드는 string 타입이다.
- StatusDTO는 double 값과 string 값을 동시에 담는 DTO이다.
    
    ```java
    private double dou_value;
    private String str_value;
    ```
    
- mqttPublisherDTO의 msg에 아무것도 담기지 않는다.

## RateLimit

사용자 IP 별로 RateLimit가 구현되며 120초에 60회 제한으로 한다.

- BucketConfig : Bucket 생성과 반환 메서드 구현
    
    ```java
    @Configuration
    public class BucketConfig {
    
    		// 사용자 IP 별 Bucket 저장
        private Map<String, Bucket> limit_map = new ConcurrentHashMap<>();
    
        // IP 호출
        private String getIP (HttpServletRequest httpServletRequest){
            return httpServletRequest.getRemoteAddr();
        }
    
        // Bucket 반환
        public Bucket resolveBucket(HttpServletRequest httpServletRequest){
            return limit_map.computeIfAbsent(getIP(httpServletRequest), k -> CreateBucket());
        }
    
        private Bucket CreateBucket(){
            
            //120초에 60개의 토큰씩 충전
            final Refill refill = Refill.intervally(60, Duration.ofSeconds(120));
    
            //버킷의 최대 크기는 60개
            final Bandwidth limit = Bandwidth.classic(60, refill);
    
            return Bucket.builder()
                    .addLimit(limit)
                    .build();
        }
        
    }
    ```
    

- RateLimitFilter : request 에서 IP를 추출하고 Bucket을 가져와 토큰이 남아있는지 확인
    
    ```java
    package com.smartfarm.chameleon.global.filter;
    
    import java.io.IOException;
    
    import org.apache.http.HttpStatus;
    import org.springframework.web.filter.OncePerRequestFilter;
    
    import com.smartfarm.chameleon.global.config.BucketConfig;
    
    import io.github.bucket4j.Bucket;
    import io.github.bucket4j.ConsumptionProbe;
    import jakarta.servlet.FilterChain;
    import jakarta.servlet.ServletException;
    import jakarta.servlet.http.HttpServletRequest;
    import jakarta.servlet.http.HttpServletResponse;
    import lombok.extern.slf4j.Slf4j;
    
    @Slf4j
    public class RateLimitFilter extends OncePerRequestFilter {
    
        private final BucketConfig bucketConfig;
    
        public RateLimitFilter(BucketConfig bucketConfig){
            this.bucketConfig = bucketConfig;
        }
    
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
                throws ServletException, IOException {
            
            Bucket bucket = bucketConfig.resolveBucket(request);
            ConsumptionProbe use_bucket = bucket.tryConsumeAndReturnRemaining(1);
    
            log.debug("접속 IP 주소 : {}", request.getRemoteAddr());
    
            if(use_bucket.isConsumed()){
                log.info("RateLimit 통과");
            }else{
    
                log.info("RateLimit 제한");
    
                // 다음 리필까지 남은 시간(다음 초기화 시간)을 나노초에서 초로 변환
                long nanoRateTime = use_bucket.getNanosToWaitForRefill();
                long secondRateWait = (long) Math.ceil((double) nanoRateTime / 1_000_000_000.0);
    
                response.setStatus(HttpStatus.SC_TOO_MANY_REQUESTS); // 429 상태 코드
                response.addHeader("X-RateLimit-Limit", String.valueOf(60)); // 요청 제한 횟수 
                response.addHeader("X-Ratelimit-Retry-After", String.valueOf(secondRateWait)); // 다음 요청까지 남은 시간
                response.setContentType("text/plain;charset=UTF-8" );
                response.getWriter().write("너무 많은 요청이 시도되었습니다.");
                response.getWriter().flush();
                return;
            }
    
            // 다음 필터로 넘기기
            filterChain.doFilter(request, response); 
        }
        
    }
    
    ```
    


> 💡 **Filter vs Interceptor** 
Interceptor 로 구현하면 모든 필터를 다 거친 후에 실행되기 때문에 RateLimit의 목적에 맞지 않는다. <br>
→ JWT를 검증하기 전에 먼저 RateLimit를 확인해야 하기 때문에 Filter로 JwtAuthenticationFilter 앞에 구현한다.
```java
@Bean
public SecurityFilterChain filterChain (HttpSecurity http) throws Exception {
    http
            .httpBasic(basic -> basic.disable())  // basic auth 사용 X
            .csrf(csrf -> csrf.disable())       // csrf 보안을 사용 X
            ...
            .addFilterBefore(new RateLimitFilter(bucketConfig), UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(new JwtAuthenticationFilter(jwtTokenProvider, userDetailsService, redisService),
                    UsernamePasswordAuthenticationFilter.class)
            ...
    return http.build();
}
```

</aside>

## Cache

OPC UA 서버와의 통신으로 인해 많은 시간이 소요되는 API의 응답 속도를 캐싱 기능을 이용해 단축한다.

→ 다만 캐싱은 결과 값이 자주 변하지 않는 API에만 적용한다.

### 설정

1. build.gradle 추가
    
    ```bash
    // spring boot cache
    implementation 'org.springframework.boot:spring-boot-starter-cache'
    ```
    
2. Cacheconfig : 저장할 캐시 이름과 해당 캐시의 설정을 저장한다.
    - `.disableCachingNullValues()` : Null값은 저장하지 않는다.
    - `.entryTtl(Duration.ofDays(1))` : 캐시의 TTL 기본 설정
    - `.serializeKeysWith` : Key값 Serialize 설정
    
    ```java
    package com.smartfarm.chameleon.global.config;
    
    import java.time.Duration;
    import java.util.HashMap;
    
    import org.springframework.cache.annotation.EnableCaching;
    import org.springframework.context.annotation.Bean;
    import org.springframework.context.annotation.Configuration;
    import org.springframework.data.redis.cache.RedisCacheConfiguration;
    import org.springframework.data.redis.cache.RedisCacheManager;
    import org.springframework.data.redis.connection.RedisConnectionFactory;
    import org.springframework.data.redis.serializer.RedisSerializationContext;
    import org.springframework.data.redis.serializer.StringRedisSerializer;
    
    @Configuration
    @EnableCaching
    public class CacheConfig {
    
        @Bean
        public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
    
            // 기본 configuration 생성
            RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                                                .disableCachingNullValues()
                                                .entryTtl(Duration.ofMinutes(60))
                                                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()));
    
            // 특정 캐시들의 configuration을 저장할 HashMap
            HashMap<String, RedisCacheConfiguration> configMap = new HashMap<>();
    
            // read_house_info 캐시 configuration 설정
            configMap.put("read_house_info", RedisCacheConfiguration.defaultCacheConfig()
                                            .entryTtl(Duration.ofDays(1)));
            configMap.put("read_house_name_list", RedisCacheConfiguration.defaultCacheConfig()
                                            .entryTtl(Duration.ofDays(1)));                                
    
           return RedisCacheManager.RedisCacheManagerBuilder.fromConnectionFactory(connectionFactory).cacheDefaults(config)
                            .withInitialCacheConfigurations(configMap).build();                        
    
        }
        
    }
    
    ```
    
3. Application.java : `@EnableCaching` 어노테이션 추가
    
    ```java
    @SpringBootApplication
    @EnableCaching
    @MapperScan("com.smartfarm.chameleon.domain.*.dao")
    public class ChameleonApplication {
    
    	public static void main(String[] args) {
    		SpringApplication.run(ChameleonApplication.class, args);
    	}
    
    }
    ```
    

### 사용 예시

- 캐시 생성
    
    ```java
    @Cacheable(value = "read_house_info")
    public List<HouseInfoDTO> read_house(int user_pk){
    ```
    
- 캐시 삭제
    
    ```java
    @CacheEvict(value = {"read_house_name_list", "read_house_info"}, key="#p0")
    public void update_house_name(int user_pk, HouseInfoDTO houseInfoDto){
    ```
    
- 캐시 확인 : 캐시는 Redis에 저장되며 `C:\Program Files\Redis\redis-cli.exe` 을 실행해 저장된 key와 value를 확인할 수 있다.
    - `keys *` : 저장된 key 목록 확인
    - `get [key name]`  : 해당 key의 value 확인
    - `del [key name]`  : 해당 key와 value 삭제
    
    ![alt text](image/image-9.png)
    


> 💡 **Spring Boot의 자동 키 지정**
처음 캐싱 값을 생성할 때 아래와 같이 key가 지정되어 있지 않다면 Spring Boot에서 자동으로 파라미터 값인 `user_pk`를 추가해 캐싱을 생성한다.

```java
@Cacheable(value = "read_house_info")
public List<HouseInfoDTO> read_house(int user_pk){
```
> 만약 user_pk가 1이라면 아래와 같이 `read_house_info::1`이 생성되는 것이다.

![alt text](image/image-10.png)

</aside>

## Backup

### 로그 백업

- Logstash를 통해 모든 로그가 Elastic Search에 전달되어 저장된다.
    
    ![alt text](image/image-11.png)
    
- 저장된 로그는 Kibana의 discover 메뉴를 통해서 확인할 수 있다.
    
    ![alt text](image/image-12.png)
    
- 로그는 사용자가 정의한 필터를 통해서 검색할 수 있다.
    
    ![alt text](image/image-13.png)
    

### DB  백업

![alt text](image/image-14.png)

## ELK 에러 관리자 알림

### ElastAlert2 클라우드 구성 요소

- config.yaml : ElasticSearch 와 연동 등 메인 설정 파일
- smtp_auth.yaml : 이메일과 비밀번호
    
    → smtp 설정은 config.yaml에 정의해둔 후 rule에서는 수신자만 작성하는 형태로 사용한다.
    
- rule.yaml : 알림 규칙 설정


> - SMTP Relay : 발신자 서버에서 중간 **릴레이 서버를 거쳐 수신자 서버로 전달**되는 방식 <br>
     → 보안 설정으로 특정 IP 외 수신 차단, 앱 비밀번호 사용, TLS와 같은 암호화 프로토콜을 사용할 수 있어 SMTP 대신 SMTP Relay를 선택하였다. <br>
>    
> - 앱 비밀번호 설정 : ElastAlert2에서 smtp-relay를 설정할 때는 계정의 실제 비밀번호가 아니라 앱 비밀번호를 따로 생성해서 사용해야 한다.
</aside>

### ElastAlert2 Spring Boot 구성 요소

![alt text](image/image-15.png)

- LoggingFilter
    - request를 ContentCachingRequestWrapper로 wrapping 후 다음 filter에 전달
    - request attribute에 ContentCachingRequestWrapper 저장
    - 로그 추적용 trace_id 추가
    
    ```java
    @Slf4j 
    public class LoggingFilter extends OncePerRequestFilter {
        
        
        
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
                throws ServletException, IOException {
    
            // 추적용 trace_id 생성
            String traceId = UUID.randomUUID().toString();
            MDC.put("trace_id", traceId);
    
            // request를 ContentCachingRequestWrapper로 wrapping
            ContentCachingRequestWrapper cachedRequest = new ContentCachingRequestWrapper(request, 1024);
    
            // request에 속성으로 저장 : 추후 ExceptionHandler에서 사용할 수 있도록 request attribute에 저장한다.
            // ExceptionHandler에서는 HttpServletRequest request로 request를 받기 때문에 ContentCachingRequestWrapper이 아닐 수도 있다.
            request.setAttribute("CONTENT_CACHING_REQUEST_WRAPPER", cachedRequest);
    
            filterChain.doFilter(cachedRequest, response);
    
            // 테스트용 - 꼭 doFilter 이후에 로그를 찍어야 캐싱된 데이터를 읽을 수 있다.
            // log.info("uri : {}, body : {}", cachedRequest.getRequestURI(), new String(cachedRequest.getContentAsByteArray(), StandardCharsets.UTF_8) );
            
        }
        
    }
    
    ```
    

- GlobalExceptionHandler : 기존의 GlobalExceptionHandler에서 아래 사항을 추가하였다.
    - `loggingException` : 에러 로그를 상세히 출력하는 공통 메서드
        - request에서 uri와 ContentCachingRequestWrapper를 읽어온다.
        - ContentCachingRequestWrapper에서 request body를 읽어온다.
        - MDC를 사용해 로그에 해당 데이터를 추가한다.
    - 개별 에러 처리 메서드에서 `loggingException` 메서드를 호출한다
    - `handleException` : 개별 에러 처리 메서드에서 잡지 못한 에러들은 `handleException` 메서드에서 공통으로 처리한다.
    
    ```java
    @Slf4j
    @RestControllerAdvice
    public class GlobalExceptionHandler  {
    
        @ExceptionHandler(ConnectException.class)
        public ResponseEntity<String> handleConnectException(ConnectException e, HttpServletRequest request){
            
            log.error("GlobalExceptionHandler : ConnectException 발생 " );
    
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body("서버 내부 오류입니다.");
        }
    
        @ExceptionHandler(MalformedURLException.class)
        public ResponseEntity<String> handleMalformedURLException(MalformedURLException e, HttpServletRequest request){
            log.error("GlobalExceptionHandler : MalformedURLException 발생");
    
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body("올바른 요청이 아닙니다.");
        }
    
        @ExceptionHandler(IOException.class)
        public ResponseEntity<String> handleIOException(IOException e, HttpServletRequest request){
            log.error("GlobalExceptionHandler : IOException 발생");
    
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("처리 과정 중 오류가 발생했습니다. 요청을 다시 확인해 주세요.");
        }
    
        @ExceptionHandler(SSLHandshakeException.class)
        public ResponseEntity<String> handleSSLHandshakeException(SSLHandshakeException e, HttpServletRequest request){
            log.error("GlobalExceptionHandler : SSLHandshakeException 발생");
    
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.UNAUTHORIZED)
                    .body("인증되지 않은 사용자입니다. 요청을 거절합니다.");
        }
    
        @ExceptionHandler(SSLPeerUnverifiedException.class)
        public ResponseEntity<String> handleSSLPeerUnverifiedException(SSLPeerUnverifiedException e, HttpServletRequest request){
            log.error("GlobalExceptionHandler : SSLPeerUnverifiedException 발생");
    
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.UNAUTHORIZED)
                    .body("인증되지 않은 사용자입니다. 요청을 거절합니다.");
        }
    
        /* 개별 에러 메서드에서 잡지 못한 에러 처리 */
        @ExceptionHandler(Exception.class)
        public ResponseEntity<String> handleException(Exception e,HttpServletRequest request){
            
            loggingException(e, request);
    
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("서버 내부 오류입니다.");
    
        }
    
        /* 각 에러의 상세 로그를 남기는 공통 메서드 */
        public void loggingException(Exception e, HttpServletRequest request){
    
            // request 에서 캐싱된 ContentCachingRequestWrapper 꺼내기
            ContentCachingRequestWrapper wrapper = (ContentCachingRequestWrapper) request.getAttribute("CONTENT_CACHING_REQUEST_WRAPPER");
    
            // request에서 uri 꺼내기
            String uri = request.getRequestURI();
    
            // ContentCachingRequestWrapper 에서 body 꺼내기
            String body = new String(wrapper.getContentAsByteArray(), StandardCharsets.UTF_8);
    
            // 로그에 uri와 body를 추가
            MDC.put("uri", uri);
            MDC.put("body", body);
    
            log.error("GlobalExceptionHandler : 예외 발생");
    
            MDC.clear();
    
        }
        
    }
    
    ```
    

- Log4j2 : 기존의 Log4j2 설정에서 아래 사항을 추가하였다.
    - `properties="true"`  추가 : ThreadContext Map에 포함된 모든 속성들을 Json 로그 출력 결과에 포함시키도록 하는 설정이다.
        
        → ThreadContext Map은 MDC를 사용해 채울 수 있다.
        
    - 각 로그에 trace_id, uri와 body 출력 및 []로 정리
    
    ```xml
    <?xml version="1.0" encoding="UTF-8"?>
    <Configuration status="WARN">
    
    		<Properties>
            <!-- docker-compose 환경변수 가져오기 -->
            <Property name="LOGSTASH_HOST" value="${env:LOGSTASH_HOST:-localhost}"/>
        </Properties>
    
        <Appenders>
            <!-- Console Appender for local output -->
            <Console name="ConsoleAppender" target="SYSTEM_OUT">
                <PatternLayout pattern="%highlight{%d{yyyy-MM-dd HH:mm:ss.SSS} [%t] [%-5level] [%logger{36}:%L] [%X{trace_id}] [%X{uri}] [%X{body}] - %msg%n}"/>
            </Console>
    
            <!-- Socket Appender to send logs to Logstash -->
            <Socket name="LogstashAppender" host="${LOGSTASH_HOST}" port="5000" protocol="TCP">
                <JsonLayout complete="false" compact="true" eventEol="true" properties="true" />
            </Socket>
        </Appenders>
    
        <Loggers>
            <Root level="DEBUG">
                <AppenderRef ref="ConsoleAppender"/>
                <AppenderRef ref="LogstashAppender">
                <!-- 필터를 적용해 모든 로그에서 INFO만 전달 -->
                    <Filters>
                        <ThresholdFilter level="INFO" onMatch="ACCEPT" onMismatch="DENY"/>
                    </Filters>
                </AppenderRef>
            </Root>
        </Loggers>
    </Configuration>
    ```
    

- 민감 정보 에러 별도 처리 : 사용자 정보를 CRUD하는 API에서 에러가 발생할 때 GlobalExceptionHandler 에서 처리하면 body를 로그에 출력하면서 사용자 민감 정보가 노출된다.
    
    → 따라서 GlobalExceptionHandler 에서 에러가 처리되지 않도록 에러를 별도로 처리한다.
    
    - UserService : 정상 수행될 경우 `Optional`에 결과 값을 저장해 반환, 실패할 경우 `Optional.empty()`를 반환
    - UserController : 반환 값이 존재한다면 **`HttpStatus**.OK` , **`HttpStatus**.CREATED`로 결과 값 반환, 존재하지 않을 경우 **`HttpStatus**.BAD_REQUEST`, **`HttpStatus**.NOT_FOUND` 반환
    - FCMService : fcm_token, body 로그 출력 구문 제거

### 예시

에러가 발생하면 아래와 같이 설정한 관리자 메일로 알림이 발송된다.

메일에는 아래와 같은 내용이 포함된다.

- 에러 발생 시간
- 에러가 발생한 trace_id
- 에러가 발생한 API
- 에러를 처리한 LoggerName
- 에러가 발생한 API의 Request Body
- 발생한 에러
- Kibana url

![alt text](image/image-16.png)

url을 누른 후 Data View를 바꿔주면 아래와 같이 발생한 로그를 자세히 알 수 있으며 메일의 trace_id를 복사해 kibana에서 검색하면 오류가 발생한 해당 API의 모든 처리 로그를 볼 수 있다.

![alt text](image/image-17.png)

## Request Payload 암호화

![alt text](image/image-18.png)

### 암호화 범위

개인 정보를 포함하는 API만 암호화한다.

- fcm api
- 사용자 정보 CUR 및 회원가입
- 로그인

### 암호화 구성 요소

- RsaKeyHolder Component : RSA 비밀 키를 String으로 불러온 후 PrivateKey로 변환
    
    ```java
    @Slf4j
    @Component 
    public class RsaKeyHolder {
        
        public PrivateKey PRIVATE_KEY;
    
        public RsaKeyHolder (@Value("${rsa.private-key.filename}") String privateKeyFile){
    
            try {
                // 파일에서 비밀 키를 불러옴
                ClassPathResource privateKeyResource = new ClassPathResource(privateKeyFile);
                String stringKey = new BufferedReader(new InputStreamReader(privateKeyResource.getInputStream()))
                                .lines().collect(Collectors.joining("\n"));
                                
                stringKey = stringKey 
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s+", "")
                    .replaceAll("\\n", "");
                
                // 비밀 키를 PrivateKey 객체로 변환
                byte[] decoded = Base64.getDecoder().decode(stringKey);
                PRIVATE_KEY = KeyFactory.getInstance("RSA")
                            .generatePrivate(new PKCS8EncodedKeySpec(decoded));
    
            } catch (Exception e) {
                log.error("에러 발생으로 비밀 키 생성 실패 : {}", e);
            }
    
        }
    
    }
    ```
    
- RSADecodeFilter :  개인정보가 포함된 API라면 DecodeRequestWrapper 호출과 함께 RsaKeyHolder 를 전달
    
    ```java
    @Slf4j
    public class RSADecodeFilter extends OncePerRequestFilter {
        
        
        private final RsaKeyHolder rsaKeyHolder;
    
        public RSADecodeFilter(RsaKeyHolder rsaKeyHolder){
            this.rsaKeyHolder = rsaKeyHolder;
        }
    
        // 개인정보가 포함된 API
        public static final List<String> USER_INFO_API = List.of(
            "/login", "/user/serial", "/user/sign_up", "/user/update", "/fcm/send_message", "/fcm/update_fcm_token"
        );
    
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
                throws ServletException, IOException {
            
    
            // 개인정보가 포함된 API가 아니라면 넘긴다.
            if(!USER_INFO_API.contains(request.getRequestURI())){
    
                log.info("개인정보가 포함된 API가 아닙니다.");
    
                filterChain.doFilter(request, response);
                return;
            }
    				
    
            log.info("복호화 단계로 넘어갑니다.");
            // DecodeRequestWrapper에 
            filterChain.doFilter(new DecodeRequestWrapper(request, rsaKeyHolder), response);
        }
    
    }
    
    ```
    
- DecodeRequestWrapper : Cipher를 통한 복호화 후 request 대신 controller에서 사용됨
    - 전달된 request에서 body를 추출한다.
    - 전달된 RsaKeyHolder에서 PrivateKey 객체를 추출한다.
    - Cipher 객체를 생성해 PrivateKey 객체를 기반으로 복호화를 진행한다.
    - 복호화된 데이터를 저장
    
    ```java
    @Slf4j
    public class DecodeRequestWrapper extends HttpServletRequestWrapper {
    
        // 여러번 읽을수 있게 복호화한 내용을 바이트로 들고 있는다
        private byte[] body;
    
        public DecodeRequestWrapper(HttpServletRequest request, RsaKeyHolder rsaKeyHolder) {
            super(request);
            
            try {
                // request의 body 추출, 이후 원래 스트림을 다시 읽을 수 없음
                byte[] raw = IOUtils.toByteArray(request.getInputStream());
                String encrypted = new String(raw, StandardCharsets.UTF_8).replace("\"", "");
                byte[] encryptedBytes = Base64.getDecoder().decode(encrypted);
    
    				    // 복호화
    		        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
    						cipher.init(Cipher.DECRYPT_MODE, rsaKeyHolder.PRIVATE_KEY);
    						byte[] decrypted = cipher.doFinal(encryptedBytes);
    						this.body = decrypted;
    				    
                log.info("복호화 성공");
    
            } catch (Exception e) {
                log.error("복호화 실패 : {}", e);
            }
        }
    
        // @RequestBody 가 부르는 메서드, 부를때마다 새 스트림을 준다
        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return bais.read();
                }
    
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }
    
                @Override
                public boolean isReady() {
                    return true;
                }
    
                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    
        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    
        
    }
    
    ```
    

### 암호화 적용

- Vue의 Network에서 Request Payload가 암호화되어 전달된다.
    
    ![alt text](image/image-19.png)
    

- Spring Boot에서 복호화가 성공해 이전처럼 정상적으로 로그인이 가능하다.
    
    ![alt text](image/image-20.png)
    
