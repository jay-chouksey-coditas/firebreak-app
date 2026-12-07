package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rules for a user's contact methods: phones are E.164, email looks like an address, at most one primary per
 * type. There is no PUSH type: push goes to the user's own devices and is not a contact method (I3).
 */
public final class ContactMethodValidator {

    /** E.164: '+', a non-zero first digit, 8 to 15 digits in total. */
    private static final Pattern E164 = Pattern.compile("^\\+[1-9]\\d{7,14}$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    public static final int MAX_METHODS = 20;
    public static final int MAX_VALUE_LENGTH = 320;

    private ContactMethodValidator() {}

    public static boolean isE164(String value) {
        return value != null && E164.matcher(value).matches();
    }

    public static boolean isEmail(String value) {
        return value != null && value.length() <= MAX_VALUE_LENGTH && EMAIL.matcher(value).matches();
    }

    /** @throws ValidationException listing every problem found */
    public static void validate(List<ContactMethod> methods) {
        List<String> problems = new ArrayList<>();
        if (methods.size() > MAX_METHODS) {
            problems.add("at most " + MAX_METHODS + " contact methods");
        }
        Set<ContactMethodType> primaries = EnumSet.noneOf(ContactMethodType.class);
        for (int i = 0; i < methods.size(); i++) {
            ContactMethod m = methods.get(i);
            String at = "contactMethods[" + i + "]";
            if (m.value().length() > MAX_VALUE_LENGTH) {
                problems.add(at + ".value is too long");
            }
            switch (m.type()) {
                case PHONE_SMS, PHONE_VOICE -> {
                    if (!isE164(m.value())) {
                        problems.add(at + ".value must be a phone number in E.164 format, e.g. +14155550123");
                    }
                }
                case EMAIL -> {
                    if (!isEmail(m.value())) {
                        problems.add(at + ".value must be an email address");
                    }
                }
                case SLACK -> { /* any non-blank handle or id */ }
            }
            if (m.primary() && !primaries.add(m.type())) {
                problems.add(at + ": only one " + m.type() + " contact method can be primary");
            }
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Invalid contact methods", problems);
        }
    }
}
