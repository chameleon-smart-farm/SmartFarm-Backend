package com.smartfarm.chameleon.domain.house_machine.application;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import com.smartfarm.chameleon.domain.house.dao.HouseMapper;
import com.smartfarm.chameleon.domain.house_machine.dto.MachineListDTO;
import com.smartfarm.chameleon.domain.house_machine.dto.MachineSetDTO;
import com.smartfarm.chameleon.domain.house_machine.dto.MachineStatusDTO;
import com.smartfarm.chameleon.domain.mqtt.application.MqttPublisher;
import com.smartfarm.chameleon.global.config.MQTTConfig;
import com.smartfarm.chameleon.global.toHouse.HttpHouse;

import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import org.json.simple.JSONObject;
import org.json.simple.JSONArray;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class HouseMachineService {

    @Autowired
    private HttpHouse httpHouse;

    @Autowired
    private HouseMapper houseMapper;

    @Autowired
    private MqttPublisher mqttPublisher;

    // ExecutorService - 공용 스레드 대신 사용할 스레드
    // private ExecutorService executor = Executors.newFixedThreadPool(5);
    @Autowired
    @Qualifier("executor")
    private TaskExecutor executor;

    /**
     * 농장 서버에 모터 상태를 조회 요청을 보내는 메서드
     * 
     * @param house_id
     * @return
     */
    public MachineStatusDTO get_motor_status(int house_id){

        // 농장 아이디로 농장의 백엔드 주소 가져오기
        String get_url = houseMapper.read_back_url(house_id) + "/house_machine/motor/status";

        // get 요청 - 모터 상태
        JSONObject res_result = (JSONObject) httpHouse.get_http_connection(get_url).get();

        // 결과 생성
        // MachineStatusDTO result = new MachineStatusDTO();
        // result.setValue(Boolean.parseBoolean(res_result.get("motor_status").toString()));

        // 결과 출력
        // log.info("get_motor_status - 모터 상태 : " + result.isValue());

        return null;
    }
    
    /**
     * 농장 서버에 모터 on/off 요청을 보내는 메서드
     * 
     * @param house_id
     * @param status
     */
    public void motor_on_off(int house_id, MachineStatusDTO status){

        // 농장 아이디로 농장의 백엔드 주소 가져오기
        String post_url = houseMapper.read_back_url(house_id) + "/house_machine/motor/on_off";

        // post 요청 - 모터 on/off
        httpHouse.post_http_connection(post_url, status);

    }

    /**
     * 사용자가 보유하고 있는 기기 리스트를 반환받는 메서드
     * 
     * 전달받은 value를 JsonArray로 변경해
     * Array 안의 각 값을 다시 MachineListDTO로 변경해 result 에 담아 반환
     * 
     * @param house_id
     * @return
     */
    public CompletableFuture<List<MachineListDTO>> read_user_machine_list(int house_id) {

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, "user_device_list", "user_device_list");

        log.debug("HouseMachineService - read_user_machine_list : MQTT 메시지 발행 후 결과 대기 중");

        return future.thenApplyAsync(response -> {
                            
                            try {
                               
                                // json parser를 통해 Object로 변환
                                JSONParser jsonParser = new JSONParser();
                                JSONArray response_result = (JSONArray) jsonParser.parse(response); 
                                log.info("HouseMachineService - read_user_machine_list : Json 리스트 변환 : " + response_result.toString());

                                // 사용자에게 보낼 결과 값
                                List<MachineListDTO> result = new ArrayList<>();

                                // List 처리
                                for(Object o : response_result){

                                    // List 안의 요소를 JsonObject로 변환
                                    JSONObject jsonObject = (JSONObject) o;

                                    MachineListDTO machineListDTO = new MachineListDTO();
                                    machineListDTO.setUser_device_id(Integer.parseInt(jsonObject.get("user_device_id").toString()));
                                    machineListDTO.setUser_device_name(jsonObject.get("user_device_name").toString());
                                    machineListDTO.setDevice_type_short_name(jsonObject.get("device_type_short_name").toString());
                                    machineListDTO.setUser_device_activate(Integer.parseInt(jsonObject.get("user_device_activate").toString()));

                                    result.add(machineListDTO);
                                }

                                log.debug("HouseMachineService - read_user_machine_list : 성공적으로 {}를 전달받았습니다.", result.toString());

                                return result;

                            } catch (ParseException e) {

                                // 예외는 whenComplete와 controller의 exceptionally에서 처리
                                throw new RuntimeException(e);
                            }

                        }, executor)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseMachineService - read_user_machine_list : " + ex.getClass() + "예외 발생");
                            }
                        });
    }

    /**
     * 농장에 기기의 상태 반환을 요청하는 메서드
     * 
     * @param machine_kind : 요청할 기기 종류
     * @param house_id : device_id를 알아옴
     * @return : 읽어온 boolean 값을 반환
     */
    public CompletableFuture<MachineStatusDTO> read_machine_status(String machine_kind, int house_id){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, machine_kind, "status");

        log.debug("HouseMachineService - read_machine_status : MQTT 메시지 발행 후 결과 대기 중");

        return future.thenApplyAsync(response -> {
                            
                            log.debug("HouseMachineService - read_machine_status : 성공적으로 {}를 전달받았습니다.", response);

                            MachineStatusDTO result = new MachineStatusDTO();
                            result.setValue(Integer.parseInt(response));

                            return result;

                        }, executor)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseMachineService - read_machine_status : " + ex.getClass() + "예외 발생");
                            }
                        });
    }

    /**
     * 
     * 사용자 요청에 따라 기기의 상태를 변경하는 메서드
     * 
     * @param machine_kind : 요청할 기기 종류
     * @param house_id : device_id를 알아옴
     * @param status : 사용자가 조작한 boolean 값
     */
    public CompletableFuture<String> update_machine_on_off(String machine_kind, int house_id, MachineStatusDTO status){
        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, machine_kind, "operate", status.getValue());

        log.debug("HouseMachineService - read_machine_status : MQTT 메시지 발행 후 결과 대기 중");

        return future.whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseMachineService - read_machine_status : " + ex.getClass() + "예외 발생");
                            }else {
                                log.debug("HouseMachineService - read_machine_status : 성공적으로 {}를 전달받았습니다.", result);
                            }
                        });
    }

    public CompletableFuture<MachineSetDTO> read_user_set_status(String user_set_kind, int house_id){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, user_set_kind, "status");

        log.debug("HouseMachineService - read_user_set_status : MQTT 메시지 발행 후 결과 대기 중");

        return future.thenApplyAsync(response -> {
                            
                            double dou_rsp = Double.parseDouble(response);

                            log.debug("HouseMachineService - read_user_set_status : 성공적으로 {}를 전달받았습니다.", dou_rsp);

                            MachineSetDTO result = new MachineSetDTO();
                            result.setValue(dou_rsp);
                            
                            return result;

                        }, executor)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseMachineService - read_user_set_status : " + ex.getClass() + "예외 발생");
                            }
                        });

    }
    public CompletableFuture<String> update_user_setting (String user_set_kind, int house_id, MachineSetDTO set_value){

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(house_id, user_set_kind, "operate", set_value.getValue());

        log.debug("HouseMachineService - update_user_setting : MQTT 메시지 발행 후 결과 대기 중");

         return future.whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseMachineService - update_user_setting : " + ex.getClass() + "예외 발생");
                            }else {
                                log.debug("HouseMachineService - update_user_setting : 성공적으로 {}를 전달받았습니다.", result);
                            }
                        });

    }
}
