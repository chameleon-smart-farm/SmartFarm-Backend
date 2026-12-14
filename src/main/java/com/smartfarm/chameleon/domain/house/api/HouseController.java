package com.smartfarm.chameleon.domain.house.api;


import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.smartfarm.chameleon.domain.house.application.HouseService;
import com.smartfarm.chameleon.domain.house.dto.HouseInfoDTO;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;




@Slf4j
@RequestMapping("/house")
@Tag(name = "House Info API", description = "농장 서버에 저장되어 있는 농장 정보 조회")
@RestController
public class HouseController {
    
    @Autowired
    private HouseService houseService;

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

    @GetMapping("/name_list")
    @Operation(summary = "농장 이름 리스트 반환" , description = "농장 이름 리스트를 반환하는 API")
    public ResponseEntity<List<HouseInfoDTO>> read_house_name_list(@AuthenticationPrincipal(expression = "PK") int USER_PK) {
        log.info("HouseController : 농장 이름 리스트 반환 API ");
        return new ResponseEntity<>(houseService.read_house_name_list(USER_PK), HttpStatus.OK);
    }
    
    @PutMapping("/update")
    @Operation(summary = "농장 정보 수정" , description = "농장 아이디로 농장 이름과 키우는 작물 수정하는 API")
    public CompletableFuture<ResponseEntity<Void>> update_house_name(@AuthenticationPrincipal(expression = "PK") int USER_PK, @RequestBody HouseInfoDTO houseInfoDto ) {
        log.info("HouseController : 농장 정보 수정 API ");
        return houseService.update_house_name(USER_PK, houseInfoDto).thenApply(result -> new ResponseEntity<Void>(HttpStatus.OK))
                                                                    .exceptionally(ex -> {
                                                                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                                                                    
                                                                            if (cause instanceof TimeoutException) {
                                                                                return new ResponseEntity<Void>((HttpStatus.REQUEST_TIMEOUT));
                                                                            }
                                                                
                                                                        return new ResponseEntity<Void>((HttpStatus.INTERNAL_SERVER_ERROR));
                                                                    });
    }

    @PutMapping("/add_house")
    @Operation(summary = "농장 추가" , description = "농장 아이디로 농장 이름과 키우는 작물 수정하고 USER_PK와 연결")
    public CompletableFuture<ResponseEntity<Void>> add_house (@AuthenticationPrincipal(expression = "PK") int USER_PK, @RequestBody HouseInfoDTO houseInfoDto ) {
        log.info("HouseController : 농장 추가 API ");
        return houseService.add_house(USER_PK, houseInfoDto).thenApply(result -> new ResponseEntity<Void>(HttpStatus.OK))
                                                                    .exceptionally(ex -> {
                                                                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                                                                    
                                                                            if (cause instanceof TimeoutException) {
                                                                                return new ResponseEntity<Void>((HttpStatus.REQUEST_TIMEOUT));
                                                                            }
                                                                
                                                                        return new ResponseEntity<Void>((HttpStatus.INTERNAL_SERVER_ERROR));
                                                                    });
    }

}
