package com.kdt.nbe13152team07.global.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

// 닉네임 검증 어노테이션 정의 : 앞뒤 공백 제거 후 2~10자인지 검사
// @Size를 안 쓰는 이유 -> 공백 제거 전 길이를 세고, 이모지를 2자로 셈 (명세 규칙과 다름)
// null 검사는 @NotNull과 함께 사용
// 실패 시 400 VALIDATION_ERROR + fieldErrors.nickname (GlobalExceptionHandler가 자동 처리)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})   // 필드, 매개변수, record 필드에 붙일 수 있도록 설정
@Retention(RetentionPolicy.RUNTIME)     // Runtime 중에도 정보 유지 -> 검증기가 찾을 수 있게 됨 (없으면 검증이 조용히 건너뛰어짐)
@Constraint(validatedBy = NicknameValidator.class)      // 실제 검사는 NicknameValidator가 담당
public @interface Nickname {

    // 검증 실패 시 fieldErrors.nickname에 들어갈 메시지 (사용할 때 message = "..."로 변경 가능)
    String message() default "닉네임은 공백 제외 2~10자여야 합니다.";

    // 상황별로 검증을 나누는 기능 -> Bean Validation 규칙상 반드시 있어야 하는 속성 (없으면 앱 시작 시 오류, 이 프로젝트에서는 사용 안 함)
    Class<?>[] groups() default {};

    // 실패에 심각도 같은 추가 정보를 붙이는 기능 -> Bean Validation 규칙상 반드시 있어야 하는 속성 (없으면 앱 시작 시 오류, 이 프로젝트에서는 사용 안 함)
    Class<? extends Payload>[] payload() default  {};

}
