package com.aiinterview.v2.payment.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.payment.client.UserClient;
import com.aiinterview.v2.payment.dto.OrderView;
import com.aiinterview.v2.payment.entity.Order;
import com.aiinterview.v2.payment.entity.Plan;
import com.aiinterview.v2.payment.repository.CallbackEventRepository;
import com.aiinterview.v2.payment.repository.OrderRepository;
import com.aiinterview.v2.payment.repository.PlanRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 支付核心逻辑：下单快照、回调幂等与金额校验。
 */
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private PlanRepository planRepository;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private CallbackEventRepository callbackEventRepository;
    @Mock
    private UserClient userClient;

    private PaymentService service() {
        return new PaymentService(planRepository, orderRepository, callbackEventRepository, userClient, "dummy");
    }

    private static Plan proPlan() {
        Plan plan = mock(Plan.class);
        lenient().when(plan.getCode()).thenReturn("pro");
        lenient().when(plan.getName()).thenReturn("专业版");
        lenient().when(plan.getDescription()).thenReturn("适合密集面试季");
        lenient().when(plan.getPriceCents()).thenReturn(3900);
        lenient().when(plan.getDurationDays()).thenReturn(30);
        lenient().when(plan.getQuotaMinutes()).thenReturn(600);
        lenient().when(plan.getReportCredits()).thenReturn(30);
        lenient().when(plan.getResumeParseCredits()).thenReturn(30);
        lenient().when(plan.getFeaturesJson()).thenReturn("[\"600 分钟面试时长\"]");
        lenient().when(plan.isActive()).thenReturn(true);
        return plan;
    }

    @Test
    void createOrderSnapshotsPlanPrice() {
        Plan plan = proPlan();
        when(planRepository.findById("pro")).thenReturn(Optional.of(plan));

        OrderView view = service().createOrder("u1", "pro");

        assertEquals("pro", view.planCode());
        assertEquals(3900, view.amountCents());
        assertEquals(OrderStateMachine.PENDING, view.status());
        assertEquals("", view.payUrl());
        assertEquals("专业版", view.planName());
        assertEquals(600, view.quotaMinutes());
        assertEquals(30, view.reportCredits());
        assertEquals(30, view.resumeParseCredits());
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(orderCaptor.capture());
        assertEquals("u1", orderCaptor.getValue().getUserId());
    }

    @Test
    void callbackGrantsOnceAndMarksOrderPaid() {
        Order order = Order.pending("o1", "u1", "pro", 3900, "dummy");
        Plan plan = proPlan();
        when(orderRepository.findForUpdate("o1")).thenReturn(Optional.of(order));
        when(planRepository.findById("pro")).thenReturn(Optional.of(plan));
        when(callbackEventRepository.existsById("o1")).thenReturn(false);
        when(userClient.grant(any(), any())).thenReturn(ApiResponse.ok(null));

        PaymentService.CallbackResult result = service().callback("dummy", "o1", 3900, "o1");

        assertTrue(result.ok());
        assertFalse(result.duplicate());
        assertEquals(OrderStateMachine.PAID, order.getStatus());
        ArgumentCaptor<UserClient.GrantCommand> captor = ArgumentCaptor.forClass(UserClient.GrantCommand.class);
        verify(userClient).grant(org.mockito.ArgumentMatchers.eq("u1"), captor.capture());
        assertEquals("o1", captor.getValue().refId());
        assertEquals(600, captor.getValue().minutes());
        assertEquals(30, captor.getValue().credits());
        assertEquals(30, captor.getValue().resumeParseCredits());
    }

    @Test
    void callbackUsesOrderBenefitSnapshotWhenPlanChanged() {
        Order order = Order.pending("o2", "u1", "pro", 3900, "dummy");
        order.snapshotPlan("专业版（下单时）", 30, 500, 20, 25);
        Plan plan = proPlan();
        when(orderRepository.findForUpdate("o2")).thenReturn(Optional.of(order));
        when(planRepository.findById("pro")).thenReturn(Optional.of(plan));
        when(callbackEventRepository.existsById("o2")).thenReturn(false);
        when(userClient.grant(any(), any())).thenReturn(ApiResponse.ok(null));

        service().callback("dummy", "o2", 3900, "o2");

        ArgumentCaptor<UserClient.GrantCommand> captor = ArgumentCaptor.forClass(UserClient.GrantCommand.class);
        verify(userClient).grant(org.mockito.ArgumentMatchers.eq("u1"), captor.capture());
        assertEquals(500, captor.getValue().minutes());
        assertEquals(20, captor.getValue().credits());
        assertEquals(25, captor.getValue().resumeParseCredits());
        assertEquals(30, captor.getValue().durationDays());
    }

    @Test
    void callbackOnPaidOrderIsDuplicateWithoutGrant() {
        Order order = Order.pending("o1", "u1", "pro", 3900, "dummy");
        order.markPaid();
        when(orderRepository.findForUpdate("o1")).thenReturn(Optional.of(order));

        PaymentService.CallbackResult result = service().callback("dummy", "o1", null, "o1");

        assertTrue(result.duplicate());
        verify(userClient, never()).grant(any(), any());
    }

    @Test
    void callbackRejectsAmountMismatch() {
        Order order = Order.pending("o1", "u1", "pro", 3900, "dummy");
        Plan plan = proPlan();
        when(orderRepository.findForUpdate("o1")).thenReturn(Optional.of(order));
        when(planRepository.findById("pro")).thenReturn(Optional.of(plan));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service().callback("dummy", "o1", 100, "o1"));

        assertEquals(400, error.getStatus());
        verify(userClient, never()).grant(any(), any());
    }
}
