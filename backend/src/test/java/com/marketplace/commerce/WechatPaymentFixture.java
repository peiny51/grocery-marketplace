package com.marketplace.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Drives the same simulated payment endpoints used by the storefront. */
final class WechatPaymentFixture {
    /** Prevents construction of this test utility. */
    private WechatPaymentFixture() { }

    /** Starts an owned attempt and returns the identifier required for confirmation. */
    static String startWechatPayment(MockMvc mvc, ObjectMapper json, String email, long order) throws Exception {
        var response = mvc.perform(post("/api/customer/orders/{order}/payments", order).principal(() -> email)
                .contentType(MediaType.APPLICATION_JSON).content("{\"provider\":\"WECHAT_SIMULATED\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).required("id").asText();
    }

    /** Reports success to the simulator so the caller can assert the resulting order state. */
    static ResultActions confirmWechatPayment(MockMvc mvc, String email, long order, String attempt) throws Exception {
        return mvc.perform(post("/api/customer/orders/{order}/payments/{attempt}/wechat", order, attempt)
                .principal(() -> email).contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"SUCCESS\"}"));
    }
}
