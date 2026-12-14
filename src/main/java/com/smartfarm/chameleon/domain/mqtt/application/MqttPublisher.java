package com.smartfarm.chameleon.domain.mqtt.application;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.smartfarm.chameleon.domain.house.dao.HouseMapper;
import com.smartfarm.chameleon.domain.mqtt.dto.MqttPublisherDTO;
import com.smartfarm.chameleon.global.config.MQTTConfig;

import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.crt.mqtt.MqttClientConnection;
import software.amazon.awssdk.crt.mqtt.MqttMessage;
import software.amazon.awssdk.crt.mqtt.QualityOfService;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

@Slf4j
@Service
public class MqttPublisher {
    
    // @Autowired
    // private MqttClient mqttClient;

    // // 사용자에게 메시지 전달
    // public void sendMessage(MqttPublisherDTO mqttPublisherDTO) {
    //     try {
    //         mqttClient.publish(mqttPublisherDTO.getTopic(), new MqttMessage(mqttPublisherDTO.getMessage().getBytes()));
    //     } catch (MqttException e) {
    //         throw new RuntimeException(e);
    //     }
    // }

    @Autowired
    private MqttClientConnection connection;

    @Autowired 
    private MQTTConfig mqttConfig;

    @Autowired
    private HouseMapper houseMapper;

    private final String LOCAL_TOPIC = "core/topic/tolocal/";

    private String message = "메시지가 발송 불안정, 다시 시도하겠습니다.";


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

    // mqttService - msg가 없는 오버로드
    // HouseStatusService의 센서, 시스템 모드를 읽을 때 사용
    public CompletableFuture<String> mqttService(int house_id, String path){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = new CompletableFuture<String>();
        int request_id = mqttConfig.add_future(future);

        // house_id로 device_id 가져오기
        String device_id = houseMapper.read_device_id(house_id);

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = createMqttPublisherDTO(device_id + "/" + path, request_id);
        sendMessage(mqttPublisherDTO);

        return future.orTimeout(
            10,
            TimeUnit.SECONDS);
    }

    // mqttService - int_value가 추가된 오버로드
    // HouseMachineService의 기기 상태를 operate할 때 사용
    public CompletableFuture<String> mqttService(int house_id, String path, String msg, int int_value){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = new CompletableFuture<String>();
        int request_id = mqttConfig.add_future(future);

        // house_id로 device_id 가져오기
        String device_id = houseMapper.read_device_id(house_id);

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = createMqttPublisherDTO(device_id + "/" + path, msg, request_id);
        mqttPublisherDTO.setInt_value(int_value);
        sendMessage(mqttPublisherDTO);

        return future.orTimeout(
            10,
            TimeUnit.SECONDS);
    }

    // mqttService - dou_value가 추가된 오버로드
    // HouseMachineService의 사용자 설정을 operate할 때 사용
    public CompletableFuture<String> mqttService(int house_id, String path, String msg, double dou_value){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = new CompletableFuture<String>();
        int request_id = mqttConfig.add_future(future);

        // house_id로 device_id 가져오기
        String device_id = houseMapper.read_device_id(house_id);

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = createMqttPublisherDTO(device_id + "/" + path, msg, request_id);
        mqttPublisherDTO.setDou_value(dou_value);
        sendMessage(mqttPublisherDTO);

        return future.orTimeout(
            10,
            TimeUnit.SECONDS);
    }

    // mqttService - dto가 추가된 오버로드
    // HouseService의 농장 정보를 수정할 때 사용
    public CompletableFuture<String> mqttService(int house_id, String path, String msg, Object dto){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = new CompletableFuture<String>();
        int request_id = mqttConfig.add_future(future);

        // house_id로 device_id 가져오기
        String device_id = houseMapper.read_device_id(house_id);

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = createMqttPublisherDTO(device_id + "/" + path, msg, request_id);
        sendDTO(mqttPublisherDTO, dto);

        return future.orTimeout(
            10,
            TimeUnit.SECONDS);
    }

    // MqttPublisherDTO를 Json 형태의 String으로 변환
    public void sendMessage(MqttPublisherDTO mqttPublisherDTO) {

        // mqttPublisherDTO Json 변환
        ObjectMapper objectMapper = new ObjectMapper();
        try {

            message = objectMapper.writeValueAsString(mqttPublisherDTO);
            log.debug("MQTT - Json 변환 : " + message);

        } catch (JsonProcessingException e) {
            log.debug("MQTT - Json 변환 실패");
        }

        send(mqttPublisherDTO);

    }

    // MqttPublisherDTO와 다른 DTO를 합쳐 Json 형태의 String으로 변환
    public void sendDTO(MqttPublisherDTO mqttPublisherDTO, Object dto){

        ObjectMapper objectMapper = new ObjectMapper();
        try {

            // mqttPublisherDTO JsonNode 변환
            ObjectNode root = objectMapper.valueToTree(mqttPublisherDTO);

            // root에 전달할 DTO 추가
            root.set(dto.getClass().getSimpleName(), objectMapper.valueToTree(dto));

            // 최종 Json 변환
            message = objectMapper.writeValueAsString(root);

            log.debug("MQTT - Json 변환 : " + message);

        } catch (JsonProcessingException e) {
            log.debug("MQTT - Json 변환 실패");
        }

        send(mqttPublisherDTO);
    }

    // MQTT 메시지 전달
    public void send(MqttPublisherDTO mqttPublisherDTO){

        // 발행할 MQTT 메시지 설정
        MqttMessage mqttMessage = new MqttMessage(mqttPublisherDTO.getTopic(), message.getBytes(StandardCharsets.UTF_8),
                    QualityOfService.AT_LEAST_ONCE, false);
        try {
            
            // MQTT 메시지 발행
            connection.publish(mqttMessage).get();

        } catch (Exception e) {
            log.debug("MQTT - 메시지 발행 실패");
        }

        // 모든 connect가 해제될 때까지 기다리는 메서드 (절대 주석 해제하지 말 것)
        // CrtResource.waitForNoResources();

    }

    // MqttPublisherDTO를 생성 후 반환
    public MqttPublisherDTO createMqttPublisherDTO (String topic, String msg, int request_id){

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = new MqttPublisherDTO();
        mqttPublisherDTO.setTopic(LOCAL_TOPIC + topic);
        mqttPublisherDTO.setMsg(msg);
        mqttPublisherDTO.setRequest_id(request_id);

        return mqttPublisherDTO;

    }

    // MqttPublisherDTO를 생성 후 반환
    public MqttPublisherDTO createMqttPublisherDTO (String topic, int request_id){

        // MQTT 메시지 발행
        MqttPublisherDTO mqttPublisherDTO = new MqttPublisherDTO();
        mqttPublisherDTO.setTopic(LOCAL_TOPIC + topic);
        mqttPublisherDTO.setRequest_id(request_id);

        return mqttPublisherDTO;

    }

    

}
