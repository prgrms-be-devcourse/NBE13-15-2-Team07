package com.kdt.mock_pay.Account.Repository;

import com.kdt.mock_pay.Account.Entity.Ledger;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 원장({@link Ledger}) DB 접근 인터페이스.
 * 지금은 저장({@code save})만 쓰므로 추가 메서드가 없다. (입금·승인·취소 서비스에서 호출)
 */
public interface LedgerRepository extends JpaRepository<Ledger, Long> {

}
