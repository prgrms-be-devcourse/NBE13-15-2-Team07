package com.kdt.nbe13152team07.global.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

// @Nickname의 실제 검사기 : 검사만 하고 값은 바꾸지 않음  -> 공백 제거 후 저장은 UserService 담당
// @Component 불필요 -> Hibernate Validator가 @Constraint를 보고 직접 생성
public class NicknameValidator implements ConstraintValidator<Nickname, String> {

    // 닉네임 길이 규칙 상수화 (바꾸면 Nickname의 message 문장도 같이 수정)
    private static final int MIN_LENGTH = 2;
    private static final int MAX_LENGTH = 10;

    // value -> 요청에 들어온 nickname 값 그대로
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {

        // null은 통과 -> @NotNull이 처리 (여기서도 실패시키면 메시지가 두 개 생김)
        if (value == null) {
            return true;
        }

        // 앞뒤 공백 제거 (trim과 달리 유니코드 공백까지 제거)
        String stripped = value.strip();
        // 실제 글자 수 (length는 이모지를 2자로 세고, codePointCount는 1자로 세기 때문에 명세에 따라 codePoint로 작성)
        int length = stripped.codePointCount(0, stripped.length());

        // 2자 이상 10자 이하면 통과
        return length >= MIN_LENGTH && length <= MAX_LENGTH;

    }

}
