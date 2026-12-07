package com.kdt.mock_pay.Account.Repository;

import com.kdt.mock_pay.Account.Entity.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/**
 * 통장({@link Account}) DB 접근 인터페이스. 구현체는 스프링 데이터 JPA가 자동으로 만들어 준다.
 *
 * <p>조회 메서드가 두 종류로 나뉜다:
 * <ul>
 *   <li>일반 조회 : 잔액을 바꾸지 않을 때 (통장 조회, 결제 생성, 내역 조회)</li>
 *   <li>ForUpdate 조회 : 잔액을 바꿀 때. 행 잠금으로 같은 통장을 동시에 수정하는 것을 막는다.</li>
 * </ul>
 */
public interface AccountRepository extends JpaRepository<Account, Long> {
    // M2, M6 : 경로의 핀테크이용번호로 통장 찾기
    Optional<Account> findByFintechUseNum(String fintechUseNum);

    // M1 : 새로 만든 번호가 이미 있는지
    boolean existsByFintechUseNum(String fintechUseNum);

    // 잔액을 바꿀 때 : 다른 요청이 같은 통장 잔액을 동시에 못 바꾸게 행 잠금 (SELECT ... FOR UPDATE)
    // 사용처 : PaymentService.approve / cancel (결제에 연결된 account id로 조회)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    // 입금·결제 승인처럼 잔액을 바꿀 때 : 핀테크이용번호로 찾으면서 행 잠금
    // 사용처 : AccountService.deposit (요청 경로에 핀테크이용번호가 있음)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.fintechUseNum = :fintechUseNum")
    Optional<Account> findByFintechUseNumForUpdate(@Param("fintechUseNum") String fintechUseNum);
}
