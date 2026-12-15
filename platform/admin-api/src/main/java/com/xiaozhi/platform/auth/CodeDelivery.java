package com.xiaozhi.platform.auth;

interface CodeDelivery {
    void send(String email, String code);
}
