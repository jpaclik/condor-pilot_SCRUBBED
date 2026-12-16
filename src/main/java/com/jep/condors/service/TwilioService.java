package com.jep.condors.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class TwilioService {
	
	@Value("${cell_phone_number}")
	private String myCellPhoneNumber;

	/**
	 * Global kill switch for every outbound SMS. When true, messages are logged and dropped
	 * instead of being handed to Twilio — no per-caller opt-out needed.
	 */
	@Value("${notifications.sms.suspended:false}")
	private boolean smsSuspended;


    public static final String ACCOUNT_SID = System.getenv("TWILIO_ACCOUNT_SID");
    public static final String AUTH_TOKEN = System.getenv("TWILIO_AUTH_TOKEN");

    public void sendTextMessage(String messageText) {
        if (smsSuspended) {
            log.info("SMS_SUSPENDED dropped text message: " + messageText);
            return;
        }

        try {
			Twilio.init(ACCOUNT_SID, AUTH_TOKEN);

			Message.creator( new PhoneNumber( myCellPhoneNumber ), 	// to
			                 new PhoneNumber("+18175878027"), 		// from
			                 messageText)
			       .create();
		} catch (Exception e) {
			log.error("Could not send text message - " + e.getMessage());
		}

        log.info("Sent SMS message: " + messageText);
    }
}
