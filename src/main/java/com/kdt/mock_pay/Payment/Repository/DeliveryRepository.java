package com.kdt.mock_pay.Payment.Repository;

import com.kdt.mock_pay.Payment.Entity.Delivery;
import com.kdt.mock_pay.Payment.Entity.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;


/** 우리 서버 호출 기록({@link Delivery}) DB 접근 인터페이스. 서비스는 주로 저장(save)에 사용한다. */
public interface DeliveryRepository extends JpaRepository<Delivery, Long> {

    // 결제 하나의 호출 이력 (망취소 확인, 트러블슈팅용)
    List<Delivery> findByPaymentOrderByIdAsc(Payment payment);
}
