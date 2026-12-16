package com.jep.condors.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "user_profile")
@Getter @Setter
@NoArgsConstructor
public class UserProfileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "full_name", nullable = false, length = 128)
    private String fullName;

    @Column(name = "nickname", nullable = false, length = 64)
    private String nickname;

    @Column(name = "email", nullable = false, length = 256)
    private String email;

    @Column(name = "cell_number", nullable = false, length = 32)
    private String cellNumber;

    @Column(name = "role", nullable = false, length = 32)
    private String role;

    /** Maps to AccountContext userId for the live account. 0 = no live account. */
    @Column(name = "live_account_number", nullable = false)
    private int liveAccountNumber;

    /** Maps to AccountContext userId for the paper account. 0 = no paper account. */
    @Column(name = "paper_account_number", nullable = false)
    private int paperAccountNumber;
}
