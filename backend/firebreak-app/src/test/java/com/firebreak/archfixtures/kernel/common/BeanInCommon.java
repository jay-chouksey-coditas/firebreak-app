package com.firebreak.archfixtures.kernel.common;

import org.springframework.stereotype.Component;

/** Violates: a Spring bean inside common. */
@Component
public class BeanInCommon {}
