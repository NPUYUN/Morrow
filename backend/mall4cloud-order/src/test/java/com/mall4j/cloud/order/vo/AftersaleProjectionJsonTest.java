package com.mall4j.cloud.order.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.vo.app.AftersalePageVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AftersaleProjectionJsonTest {
    @Test void requiredEmptyAndNullableFieldsSurviveTheApplicationNonEmptyDefault(){
        ObjectMapper mapper=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
        AftersaleVO aftersale=new AftersaleVO();aftersale.setEvidence(List.of());aftersale.setAvailableActions(List.of());
        aftersale.setReturnAddress(new AftersaleVO.ReturnAddress("8100",1,"联系人","13800000000","1","2","3","省","市","区","退货详细地址",0,"",null));
        aftersale.setReturnInfo(new AftersaleVO.ReturnInfo("SELF_SEND","DEMO","DEMO12345",null));
        var json=mapper.valueToTree(aftersale);
        assertTrue(json.has("evidence")&&json.get("evidence").isEmpty());
        assertTrue(json.has("availableActions")&&json.get("availableActions").isEmpty());
        assertTrue(json.has("refundId")&&json.get("refundId").isNull());
        assertTrue(json.get("returnAddress").has("postCode"));
        assertTrue(json.get("returnAddress").has("unavailableReason"));
        assertTrue(json.get("returnInfo").has("pickupAppointmentId"));
        AftersalePageVO page=new AftersalePageVO();page.setList(List.of());
        assertTrue(mapper.valueToTree(page).has("list"));
    }
}
