package com.smartfarm.chameleon.domain.house.application;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartfarm.chameleon.domain.house.dao.HouseMapper;
import com.smartfarm.chameleon.domain.house.dto.HouseInfoDTO;
import com.smartfarm.chameleon.domain.house.dto.UserHouseDTO;
import com.smartfarm.chameleon.domain.mqtt.application.MqttPublisher;
import com.smartfarm.chameleon.global.config.MQTTConfig;
import com.smartfarm.chameleon.global.toHouse.HttpHouse;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class HouseService {

    @Autowired
    private HouseMapper houseMapper;

    @Autowired
    private HttpHouse httpHouse;

    @Autowired
    private MQTTConfig mqttConfig;

    @Autowired
    private MqttPublisher mqttPublisher;

    private final JSONParser parser = new JSONParser();

    // ExecutorService - 공용 스레드 대신 사용할 스레드
    @Autowired
    @Qualifier("executor")
    private TaskExecutor executor;
    
    /**
     * 농장 정보(농장 아이디, 농장 이름, 키우는 작물, 주소) 조회
     * 사용자 pk로 농장 아이디, 농장 이름, 농장 백엔드 주소를 받아온 후
     * 농장 서버에 요청을 보낸다.
     * 
     * @param user_pk
     * @return : 농장 정보(농장 아이디, 농장 이름, 키우는 작물, 주소)가 저장된 List 반환
     */
    @Cacheable(value = "read_house_info")
    public CompletableFuture<List<HouseInfoDTO>> read_house(int user_pk){

        // 사용자 pk로 농장 아이디, 농장 이름, 농장 디바이스 아이디가 담긴 List 받아오기
        List<UserHouseDTO> url_list = houseMapper.read_house_list(user_pk);

        // 결과를 담을 List - CompletableFuture<HouseInfoDTO>객체를 저장
        List<CompletableFuture<HouseInfoDTO>> result = new ArrayList<>();

        // 백엔드 요청 - 각 요청의 반환 값은 CompletableFuture<HouseInfoDTO>객체이다.
        for(UserHouseDTO h : url_list){

            // CompletableFuture 생성 및 Map에 저장
            CompletableFuture<String> future = mqttPublisher.mqttService(h.getHouse_id(), "house_info_list", "house_info_list");

            log.debug("HouseService - read_house : MQTT 메시지 발행 후 결과 대기 중");
            
            result.add(future.thenApplyAsync(response -> {
                            
                        log.debug("HouseService - read_house : 성공적으로 {}를 전달받았습니다.", response);

                        try {

                            // 결과 생성 1 - 농장 아이디, 농장 이름 저장
                            HouseInfoDTO info_result = new HouseInfoDTO();
                            info_result.setHouse_id(h.getHouse_id());
                            info_result.setHouse_name(h.getHouse_name());

                            JSONObject json_result = (JSONObject) parser.parse(response);

                            // 결과 생성 2 - 농장 작물, 농장 주소 저장
                            info_result.setHouse_crop(json_result.get("house_crop").toString());
                            info_result.setHouse_add(json_result.get("house_add").toString());

                            return info_result;

                        } catch (ParseException e) {

                            // 예외는 whenComplete와 controller의 exceptionally에서 처리
                            throw new RuntimeException(e);
                        }

                    }, executor)
                    .whenComplete((rs, ex) -> {
                        if (ex != null) {
                            log.error("HouseService - read_house : " + ex.getClass() + "예외 발생");
                        }
                    }));
              
        }

        // 각 CompletableFuture<HouseInfoDTO>객체의 결과값을 하나의 list로 묶어 반환한다.
        // allof의 인자는 배열을 받기 때문에 우선 list를 배열로 변환한다. 
        // 이때 반환 값은 List<HouseInfoDTO> Type의 CompletableFuture이다.
        return CompletableFuture.allOf(result.toArray(new CompletableFuture[0]))
                            .thenApply(r -> {
                                return result.stream().map(CompletableFuture::join)
                                                .collect(Collectors.toList());
                            });         
        
    }

    /**
     * 사용자 pk로 사용자가 보유한 농장 이름 리스트 반환
     * 
     * @param user_pk
     * @return : 농장 이름 List 반환
     */
    @Cacheable(value = "read_house_name_list")
    public List<HouseInfoDTO> read_house_name_list(int user_pk){

        return houseMapper.read_house_name_list(user_pk);
    }

    /**
     * 농장 아이디로 농장 이름과 키우는 작물 수정
     * 농장 이름 변경은 회사 서버에서 수행
     * 농장의 키우는 작물은 농장 서버에서 수행
     * 
     * @param houseInfoDto
     */
    @CacheEvict(value = {"read_house_name_list", "read_house_info"}, key="#p0")
    @Transactional
    public CompletableFuture<String> update_house_name(int user_pk, HouseInfoDTO houseInfoDto){

        // 농장 아이디로 농장 이름 변경
        houseMapper.update_house_name(houseInfoDto);

        // CompletableFuture 생성 및 Map에 저장
        CompletableFuture<String> future = mqttPublisher.mqttService(houseInfoDto.getHouse_id(), "house_info_update", "house_info_update", houseInfoDto);

        log.debug("HouseService - update_house_name : MQTT 메시지 발행 후 결과 대기 중");

        return future.whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("HouseService - update_house_name : " + ex.getClass() + "예외 발생");
                            }else {
                                log.debug("HouseService - update_house_name : 성공적으로 {}를 전달받았습니다.", result);
                            }
                        });

    }

    /**
     *  사용자의 농장 추가
     *  - USER_PK와 HOUSE_ID 연결
     *  - update_house_name 호출 - 농장 아이디로 농장 이름과 키우는 작물 수정
     */
    @CacheEvict(value = {"read_house_name_list", "read_house_info"}, key="#p0")
    @Transactional
    public CompletableFuture<String> add_house(int USER_PK, HouseInfoDTO houseInfoDto){

        // USER_PK와 HOSUE_ID DTO에 저장
        UserHouseDTO userHouseDTO = new UserHouseDTO();
        userHouseDTO.setId(Integer.toString(USER_PK));
        userHouseDTO.setHouse_id(houseInfoDto.getHouse_id());

        // USER_PK와 HOSUE_ID 연결
        houseMapper.add_house(userHouseDTO);

        // 농장 아이디로 농장 이름과 키우는 작물 수정
        return update_house_name(USER_PK,houseInfoDto);

    }

}
