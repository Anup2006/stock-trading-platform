package com.trading.orderservice.service;

import com.trading.orderservice.client.MarketDataClient;
import com.trading.orderservice.client.UserServiceClient;
import com.trading.orderservice.dto.OrderRequest;
import com.trading.orderservice.entity.Order;
import com.trading.orderservice.entity.OrderStatus;
import com.trading.orderservice.entity.OrderType;
import com.trading.orderservice.repository.OrderRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class OrderService {
    private final OrderRepo orderRepo;
    private final MarketDataClient marketDataClient;
    private final UserServiceClient userServiceClient;
    private final KafkaTemplate<String,Object> kafkaTemplate;

    private static final String ORDER_EXECUTED_TOPIC="order.executed";
    private static final String ORDER_FAILED_TOPIC="order.failed";

    /**
     * Place BUY or SELL order
     *
     * Flow
     * 1. Get current price from market
     * 2. Calculate total amount
     * 3. Execute
     * 4. Publish order event to kafka
     */
    public Order placeOrder(OrderRequest request) {
        log.info("Placing {} order: {} x {} for user: {}",
                request.getType(),request.getQuantity(),
                request.getSymbol(),request.getUserId());

        // Step 1
        Map<String,Object> priceData = marketDataClient.getStockPrice(request.getSymbol());

        BigDecimal currPrice = new BigDecimal(
                priceData.get("price").toString());

        // Step 2
        BigDecimal totalAmount = currPrice.multiply(
                BigDecimal.valueOf(request.getQuantity()));

        //Step 3 and 4
        Order order =new Order();
        order.setUserId(request.getUserId());
        order.setSymbol(request.getSymbol());
        order.setType(request.getType());
        order.setQuantity(request.getQuantity());
        order.setPrice(currPrice);
        order.setTotalAmount(totalAmount);
        order.setStatus(OrderStatus.PENDING);

        Order savedOrder = orderRepo.save(order);
        log.info("Order created: {}",savedOrder.getId());

        try {

            if(request.getType()== OrderType.BUY){
                userServiceClient.deductFund(
                        request.getUserId(),totalAmount);
            }else{
                userServiceClient.creditFund(
                        request.getUserId(),totalAmount);
            }

            savedOrder.setStatus(OrderStatus.EXECUTED);
            savedOrder.setExecutedAt(LocalDateTime.now());
            orderRepo.save(savedOrder);

            log.info("Order EXECUTED: {} {} x {} at {}",
                    request.getType(),request.getQuantity(),
                    request.getSymbol(),currPrice);

            publishOrderEvent(ORDER_EXECUTED_TOPIC,savedOrder,null);

        } catch (Exception e) {
            savedOrder.setStatus(OrderStatus.FAILED);
            savedOrder.setFailureReason(e.getMessage());
            orderRepo.save(savedOrder);

            log.error("Order FAILED: {} reason: {}",savedOrder.getId(),e.getMessage());

            publishOrderEvent(ORDER_FAILED_TOPIC,savedOrder,e.getMessage());
        }

        return savedOrder;

    }



    private void publishOrderEvent(String topic, Order order, String reason) {
        Map<String,Object> orderEvent = new HashMap<>();
        orderEvent.put("orderId",order.getId());
        orderEvent.put("userId",order.getUserId());
        orderEvent.put("symbol",order.getSymbol());
        orderEvent.put("type",order.getType());
        orderEvent.put("quantity",order.getQuantity());
        orderEvent.put("price",order.getPrice());
        orderEvent.put("totalAmount",order.getTotalAmount());
        orderEvent.put("status",order.getStatus());
        if(reason!=null) orderEvent.put("reason",reason);

        kafkaTemplate.send(topic,order.getId(),orderEvent);

        log.info("Event Published: {} for order: {}",
                topic,order.getId());

    }


    public Order getOrder(String orderId) {
        return orderRepo.findById(orderId)
                .orElseThrow(()->new RuntimeException("Order not found: "+orderId));
    }

    public List<Order> getMyOrders(String userId) {
        return orderRepo.findByUserIdOrderByCreatedAtDesc(userId);
    }
}
