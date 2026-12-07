/*
 * This file is part of Sponge, licensed under the MIT License (MIT).
 *
 * Copyright (c) SpongePowered <https://www.spongepowered.org>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.spongepowered.vanilla.chat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.serializer.ansi.ANSIComponentSerializer;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.MessageFactory2;
import org.apache.logging.log4j.message.ReusableMessageFactory;
import org.apache.logging.log4j.message.ReusableObjectMessage;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.adventure.Audiences;
import org.spongepowered.common.adventure.SpongeAdventure;

/**
 * Message factory for log4j that will process chat components.
 */
public class ReusableComponentMessageFactory implements MessageFactory2 {
    private static final ThreadLocal<ComponentMessage> componentMessageThreadLocal = new ThreadLocal<>();
    private final ReusableMessageFactory backing = new ReusableMessageFactory();

    public static final ReusableComponentMessageFactory INSTANCE = new ReusableComponentMessageFactory();

    private ReusableComponentMessageFactory() {
    }

    private static ComponentMessage getComponentMessage() {
        @Nullable ComponentMessage message = ReusableComponentMessageFactory.componentMessageThreadLocal.get();
        if (message == null) {
            ReusableComponentMessageFactory.componentMessageThreadLocal.set((message = new ComponentMessage()));
        }
        return message;
    }


    @Override
    public Message newMessage(final Object message) {
        final ComponentMessage result = ReusableComponentMessageFactory.getComponentMessage();
        result.set(message);
        return result;
    }

    @Override
    public Message newMessage(final String message) {
        return this.backing.newMessage(message);
    }

    @Override
    public Message newMessage(final String message, final Object... params) {
        return this.backing.newMessage(message, params);
    }

    @Override
    public Message newMessage(final CharSequence charSequence) {
        return this.backing.newMessage(charSequence);
    }

    @Override
    public Message newMessage(final String message, final Object p0) {
        return this.backing.newMessage(message, p0);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1) {
        return this.backing.newMessage(message, p0, p1);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2) {
        return this.backing.newMessage(message, p0, p1, p2);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3) {
        return this.backing.newMessage(message, p0, p1, p2, p3);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4, final Object p5) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4, p5);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4, final Object p5, final Object p6) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4, p5, p6);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4, final Object p5, final Object p6, final Object p7) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4, p5, p6, p7);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4, final Object p5, final Object p6, final Object p7, final Object p8) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4, p5, p6, p7, p8);
    }

    @Override
    public Message newMessage(final String message, final Object p0, final Object p1, final Object p2, final Object p3, final Object p4, final Object p5, final Object p6, final Object p7, final Object p8, final Object p9) {
        return this.backing.newMessage(message, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9);
    }

    static class ComponentMessage extends ReusableObjectMessage {
        private static final long serialVersionUID = -3477272587468239708L;

        private Component renderParameter() {
            final Object param = this.getParameter();
            if (param instanceof ComponentLike componentLike) {
                return SpongeAdventure.render(componentLike.asComponent(), Audiences.system());
            }
            if (param instanceof net.minecraft.network.chat.Component component) {
                return SpongeAdventure.render(component, Audiences.system());
            }
            return null;
        }

        @Override
        public String getFormattedMessage() {
            final Component component = this.renderParameter();
            return component == null ? super.getFormattedMessage() : ANSIComponentSerializer.ansi().serialize(component);
        }

        @Override
        public void formatTo(final StringBuilder buffer) {
            final Component component = this.renderParameter();
            if (component == null) {
                super.formatTo(buffer);
            } else {
                buffer.append(ANSIComponentSerializer.ansi().serialize(component));
            }
        }
    }
}
